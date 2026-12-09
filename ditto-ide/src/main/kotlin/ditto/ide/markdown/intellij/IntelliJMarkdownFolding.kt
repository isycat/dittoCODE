// Ported from IntelliJ IDEA's Markdown plugin (MarkdownFoldingBuilder, MarkdownPsiStructureUtil), intellij-community
// idea/253.30387.90 (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.markdown.intellij

import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import ditto.ide.code.LinesText
import ditto.ide.code.lineStarts
import ditto.ide.markdown.MarkdownSections
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.parser.MarkdownParser
import java.util.stream.IntStream
import toolkit.text.SourceText
import toolkit.text.loc

/**
 * Markdown's fold regions as IntelliJ IDEA finds them (its Markdown plugin's MarkdownFoldingBuilder, read from 2025.3,
 * with MarkdownPsiStructureUtil's sections and the plugin's folding settings at their defaults), over the tree its
 * parser makes ([IntelliJFlavour]): lists (a nested one with its item), paragraphs (but a block quote's only one),
 * tables, block quotes, code fences and front matter, each across lines; each link's address, folded from the start
 * where longer than 10; each header's section, to before the next header of its level or higher. Placeholders as
 * IntelliJ's: what the element is, and its text shortened to 30 characters.
 */
internal object IntelliJMarkdownFolding : FoldingProvider {
    /** A text longer than this is read in parts ([ditto.ide.markdown.MarkdownSections]), each part's tree let go of once read. */
    internal const val WHOLE_CHARS = 2 shl 20

    override fun regions(given: CharSequence): List<FoldRegion> = regions(given, if (given.length > WHOLE_CHARS) MarkdownSections.LINES else 0)

    /**
     * The regions of [given], read whole where [partLines] is 0, else in parts of at least [partLines] lines (cut after [forced] all the same): the regions
     * within each part from its own tree, each top-level header's section and the tables of contents over the
     * top-level blocks of them all, as one tree of the whole would give them.
     */
    internal fun regions(given: CharSequence, partLines: Int, forced: Int = MarkdownSections.FORCED): List<FoldRegion> {
        val out = ArrayList<FoldRegion>()
        if (partLines == 0) {
            val text = given.toString()
            val tree = parse(text)
            regionsIn(text, tree, 0, out)
            val sections = Sections(text, tree, 0, top = true) { header, end -> out += FoldRegion(header.startOffset, end, placeholder(text, header, 0)) }
            sections.build()
            sections.last?.let { last -> tree.children.lastOrNull()?.let { fileEnd -> for (each in sections.hierarchy(last)) out += FoldRegion(each.startOffset, fileEnd.endOffset, placeholder(text, each, 0)) } }
            tocs(tree.children.map { Top.of(text, it, 0) }, out)
            return distinctEnds(out)
        }
        // In parts, read side by side on the common pool. Each part is read as if the text started there; a cut is kept
        // only where the parser agrees, else the parts each side of it are read as one.
        val text = given as? LinesText
        val lines = text?.lines ?: given.toString().split('\n')
        val starts = MarkdownSections.starts(lines, partLines, forced)
        val lineStarts = lineStarts(given)
        fun read(first: Int, end: Int): Part {
            text?.ensureActive()
            // With the `\n` that ends it, as the whole has it: a part's last line reads otherwise without it.
            val part = lines.subList(first, end).joinToString("\n", postfix = if (end < lines.size) "\n" else "")
            return Part.read(part, lineStarts[first], first, end)
        }
        val read = IntStream.range(0, starts.size).parallel().mapToObj { p -> read(starts[p], if (p + 1 < starts.size) starts[p + 1] else lines.size) }.toList()
        val holds = IntStream.range(1, read.size).parallel().mapToObj { p -> cutHolds(read[p - 1], read[p]) }.toList()
        val parts = ArrayList<Part>()
        var at = 0
        var current = read[0]
        while (++at < read.size) {
            if (if (current === read[at - 1]) holds[at - 1] else cutHolds(current, read[at])) {
                parts += current
                current = read[at]
                continue
            }
            // Read as one with what follows, at least twice its lines, so a block open to the end costs no more than twice the whole.
            var end = read[at].end
            while (at + 1 < read.size && end - current.first < 2 * (current.end - current.first)) end = read[++at].end
            current = read(current.first, end)
        }
        parts += current
        val tops = ArrayList<Top>()
        // The last header of the whole, as the tree visits them: in a container, its section to the file's end is its
        // container's headers' hierarchy; at the top, the top-level headers' (found once all are read).
        var lastHeader = false
        var lastHierarchy: List<FoldRegion> = emptyList()
        var lastTop = -1
        for (part in parts) {
            out += part.regions
            if (part.last) {
                lastHeader = true
                lastTop = if (part.lastTop >= 0) tops.size + part.lastTop else -1
                lastHierarchy = part.hierarchy
            }
            tops += part.tops
        }
        topSections(tops, out)
        val fileEnd = tops.lastOrNull()?.end
        if (lastHeader && fileEnd != null) {
            val chain = if (lastTop >= 0) topHierarchy(tops, lastTop) else lastHierarchy
            for (each in chain) out += FoldRegion(each.start, fileEnd, each.placeholder)
        }
        tocs(tops, out)
        return distinctEnds(out)
    }

    /**
     * The blocks of [text], their inline text left unread: of what inline reading finds, only links' destinations
     * fold, and those are read where they can be ([inline]).
     */
    private fun parse(text: String): ASTNode = MarkdownParser(IntelliJMarkdown.flavour).parse(MarkdownElementTypes.MARKDOWN_FILE, text, parseInlines = false)

    /** The leaves a full parse reads inline (MarkdownParser.InlineExpandingASTNodeBuilder): paragraphs, headers' text, table cells. */
    private val INLINE = setOf(MarkdownElementTypes.PARAGRAPH, MarkdownTokenTypes.ATX_CONTENT, MarkdownTokenTypes.SETEXT_CONTENT, GFMTokenTypes.CELL)

    /**
     * [node]'s inline reading, as a full parse makes it, where it may hold a link's destination (a `]` stands in it);
     * else null: its inline nodes, emphasis and code spans, fold nothing.
     */
    private fun inline(text: String, node: ASTNode): ASTNode? {
        if (node.type !in INLINE || node.children.isNotEmpty()) return null
        if ((node.startOffset until node.endOffset).none { text[it] == ']' }) return null
        return MarkdownParser(IntelliJMarkdown.flavour).parseInline(node.type, text, node.startOffset, node.endOffset)
    }

    /**
     * Whether the text after [before] reads from its start as it does after [before]: reading the end of [before] (its
     * last two top-level blocks, read where the parser stood at the top) and the start of [after] (its first two)
     * together gives the two read apart.
     */
    private fun cutHolds(before: Part, after: Part): Boolean {
        val together = ArrayList<String>().also { shape(parse(before.tail + after.head), 0, it) }
        val apart = ArrayList<String>().also {
            shape(parse(before.tail), 0, it)
            shape(parse(after.head), before.tail.length, it)
        }
        return together == apart
    }

    /** Every node of [tree] below the file: its type and where it stands, shifted by [shift]. */
    private fun shape(tree: ASTNode, shift: Int, out: MutableList<String>) {
        for (child in tree.children) {
            out += "${child.type.name} ${child.startOffset + shift} ${child.endOffset + shift}"
            shape(child, shift, out)
        }
    }

    /**
     * One part's reading, lines [first] to [end]: its regions but the top-level headers' sections, its top-level blocks,
     * its last header, and its [tail] and [head] that tell whether its cuts hold ([cutHolds]).
     */
    private class Part(
        val first: Int, val end: Int, val regions: List<FoldRegion>, val tops: List<Top>,
        val last: Boolean, val lastTop: Int, val hierarchy: List<FoldRegion>, val head: String, val tail: String,
    ) {
        companion object {
            /** The part [text], standing at [from] in the whole. */
            fun read(text: String, from: Int, first: Int, end: Int): Part {
                val tree = parse(text)
                val regions = ArrayList<FoldRegion>()
                regionsIn(text, tree, from, regions)
                val sections = Sections(text, tree, from, top = false) { header, end -> regions += FoldRegion(header.startOffset + from, end + from, placeholder(text, header, from)) }
                sections.build()
                val tops = tree.children.map { Top.of(text, it, from) }
                val blocks = tree.children.filter { !(it.type == MarkdownTokenTypes.EOL || it.type == MarkdownTokenTypes.WHITE_SPACE) }
                val head = text.substring(0, blocks.getOrNull(1)?.endOffset ?: text.length)
                val tail = text.substring(blocks.getOrNull(blocks.size - 2)?.startOffset ?: 0)
                val last = sections.last ?: return Part(first, end, regions, tops, false, -1, emptyList(), head, tail)
                val atTop = tree.children.indexOf(last)
                val hierarchy = if (atTop >= 0) emptyList() else sections.hierarchy(last).map { FoldRegion(it.startOffset + from, it.endOffset + from, placeholder(text, it, from)) }
                return Part(first, end, regions, tops, true, atTop, hierarchy, head, tail)
            }
        }
    }

    /** [regions] without those whose ends an earlier one has, in order: by a table of the ends packed in longs, no object made for each. */
    private fun distinctEnds(regions: List<FoldRegion>): List<FoldRegion> {
        var size = 16
        while (size < regions.size * 2) size = size shl 1
        val table = LongArray(size) { EMPTY }
        val out = ArrayList<FoldRegion>(regions.size)
        for (region in regions) {
            val key = (region.start.toLong() shl 32) or region.end.toLong()
            var at = (java.lang.Long.hashCode(key * -0x61c8864680b583ebL)) and (size - 1)
            while (table[at] != EMPTY && table[at] != key) at = (at + 1) and (size - 1)
            if (table[at] == key) continue
            table[at] = key
            out += region
        }
        return out
    }

    // No region's ends: both are never below nought.
    private const val EMPTY = Long.MIN_VALUE

    /** A top-level block of the whole: where it stands, its header level (none: [Int.MAX_VALUE]), and what it is. */
    private class Top(val start: Int, val end: Int, val level: Int, val lineBreak: Boolean, val toc: Boolean, val placeholder: String?) {
        companion object {
            fun of(text: String, node: ASTNode, shift: Int) = Top(
                node.startOffset + shift, node.endOffset + shift, level(node.type),
                node.type == MarkdownTokenTypes.EOL && text.substring(node.startOffset, node.endOffset) == "\n",
                node.type == MarkdownElementTypes.HTML_BLOCK && node.children.firstOrNull()?.let { it.type == MarkdownTokenTypes.HTML_BLOCK_CONTENT && text.substring(it.startOffset, it.endOffset) == TOC } == true,
                if (isHeaderLevel(level(node.type))) placeholder(text, node, shift) else null,
            )
        }
    }

    /**
     * Each top-level header's section ([Sections] at the top): to the end of the block before the next top-level
     * header of its level or higher, line breaks passed by. Found from the end, a stack of the headers after each.
     */
    private fun topSections(tops: List<Top>, out: MutableList<FoldRegion>) {
        // For each top-level index, the last block before it that is no line break.
        val stack = ArrayList<Int>()
        for (i in tops.indices.reversed()) {
            val top = tops[i]
            if (!isHeaderLevel(top.level)) continue
            while (stack.isNotEmpty() && tops[stack.last()].level > top.level) stack.removeAt(stack.lastIndex)
            if (stack.isNotEmpty()) {
                var k = stack.last() - 1
                while (k >= 0 && tops[k].lineBreak) k--
                if (k >= 0) out += FoldRegion(top.start, tops[k].end, top.placeholder!!)
            }
            stack += i
        }
    }

    /** [Sections.hierarchy] among the top-level blocks, from header [at]. */
    private fun topHierarchy(tops: List<Top>, at: Int): List<FoldRegion> {
        val out = ArrayList<FoldRegion>()
        var maxLevel = Int.MAX_VALUE
        for (i in at downTo 0) {
            val each = tops[i]
            if (!isHeaderLevel(each.level)) continue
            if (maxLevel <= 1) break
            if (each.level < maxLevel) {
                maxLevel = each.level
                out += FoldRegion(each.start, each.end, each.placeholder!!)
            }
        }
        return out
    }

    /** A table of contents, between two `<!-- TOC -->` blocks at the top level, as IntelliJ makes one: folded at first. */
    private fun tocs(tops: List<Top>, out: MutableList<FoldRegion>) {
        val marks = tops.filter { it.toc }
        for (i in 0 until marks.size / 2) out += FoldRegion(marks[2 * i].start, marks[2 * i + 1].end, "table of contents".loc, collapsedByDefault = true)
    }

    private fun placeholder(text: String, node: ASTNode, shift: Int): String {
        val shown = shorten(text.substring(node.startOffset, node.endOffset))
        return NAMES[node.type]?.let { "{kind}: {text}".loc("kind" to it.loc, "text" to shown) } ?: shown
    }

    /** The regions within [tree] of [text] (which stands at [shift] in the whole): all but headers' sections. */
    private fun regionsIn(text: String, tree: ASTNode, shift: Int, out: MutableList<FoldRegion>) {
        val lineStarts = lineStarts(text)
        fun lineOf(offset: Int): Int {
            var lo = 0
            var hi = lineStarts.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (lineStarts[mid] <= offset) lo = mid else hi = mid - 1
            }
            return lo
        }
        // A region of [node] from [start] to [end], where it lies across lines.
        fun add(node: ASTNode, start: Int = node.startOffset, end: Int = node.endOffset) {
            // Front matter starts folded, as IntelliJ's settings have it.
            if (lineOf(start) != lineOf(end - 1)) out += FoldRegion(start + shift, end + shift, placeholder(text, node, shift), collapsedByDefault = node.type == IntelliJTypes.FRONT_MATTER_HEADER)
        }
        fun visit(node: ASTNode, parent: ASTNode?) {
            when (node.type) {
                IntelliJTypes.FRONT_MATTER_HEADER -> add(node)
                MarkdownElementTypes.UNORDERED_LIST, MarkdownElementTypes.ORDERED_LIST ->
                    if (parent?.type == MarkdownElementTypes.LIST_ITEM) add(parent) else add(node)
                MarkdownElementTypes.LINK_DESTINATION ->
                    out += FoldRegion(node.startOffset + shift, node.endOffset + shift, "...", collapsedByDefault = node.endOffset - node.startOffset > 10)
                MarkdownElementTypes.PARAGRAPH ->
                    if (!(parent?.type == MarkdownElementTypes.BLOCK_QUOTE && parent.children.count { it.type == MarkdownElementTypes.PARAGRAPH } <= 1)) add(node)
                GFMElementTypes.TABLE, MarkdownElementTypes.BLOCK_QUOTE, MarkdownElementTypes.CODE_FENCE -> add(node)
            }
            // A paragraph in a block quote of one paragraph is passed by with what it holds, as IntelliJ's visitor returns.
            if (node.type == MarkdownElementTypes.PARAGRAPH && parent?.type == MarkdownElementTypes.BLOCK_QUOTE &&
                parent.children.count { it.type == MarkdownElementTypes.PARAGRAPH } <= 1
            ) return
            for (child in (inline(text, node) ?: node).children) visit(child, node)
        }
        visit(tree, null)
    }

    /** What opens and closes a table of contents IntelliJ makes. */
    private const val TOC = "<!-- TOC -->"

    /** IntelliJ's StringUtil.shortenTextWithEllipsis(text, 30, 5): its start and its last five, three dots between. */
    private fun shorten(text: String): String = if (text.length <= 30) text else text.substring(0, 30 - 5 - 3) + "..." + text.substring(text.length - 5)

    private val NAMES: Map<IElementType, SourceText> = mapOf(
        MarkdownElementTypes.ATX_1 to "h1", MarkdownElementTypes.ATX_2 to "h2", MarkdownElementTypes.ATX_3 to "h3",
        MarkdownElementTypes.ATX_4 to "h4", MarkdownElementTypes.ATX_5 to "h5", MarkdownElementTypes.ATX_6 to "h6",
        MarkdownElementTypes.ORDERED_LIST to "ordered list", MarkdownElementTypes.UNORDERED_LIST to "unordered list",
        MarkdownElementTypes.BLOCK_QUOTE to "block quote", GFMElementTypes.TABLE to "table",
        MarkdownElementTypes.CODE_FENCE to "code fence", IntelliJTypes.FRONT_MATTER_HEADER to "front matter",
    )

    /** A header's level: 1 to 6, the file 0, anything else none. */
    private fun level(type: IElementType): Int = when (type) {
        MarkdownElementTypes.MARKDOWN_FILE -> 0
        MarkdownElementTypes.ATX_1, MarkdownElementTypes.SETEXT_1 -> 1
        MarkdownElementTypes.ATX_2, MarkdownElementTypes.SETEXT_2 -> 2
        MarkdownElementTypes.ATX_3 -> 3
        MarkdownElementTypes.ATX_4 -> 4
        MarkdownElementTypes.ATX_5 -> 5
        MarkdownElementTypes.ATX_6 -> 6
        else -> Int.MAX_VALUE
    }

    private fun isHeader(node: ASTNode) = isHeaderLevel(level(node.type))

    private fun isHeaderLevel(level: Int) = level in 1..6

    /** Containers a section's search looks into: lists, list items and block quotes (the structure view's lists unshown). */
    private val TRANSPARENT = setOf(MarkdownElementTypes.MARKDOWN_FILE, MarkdownElementTypes.UNORDERED_LIST, MarkdownElementTypes.ORDERED_LIST, MarkdownElementTypes.LIST_ITEM, MarkdownElementTypes.BLOCK_QUOTE)

    /**
     * Each header's section (HeaderRegionsBuildingVisitor over MarkdownPsiStructureUtil.processContainer): to the end of
     * what comes before the next header, among its container's, of its level or higher; the last header's, and those it
     * lies under, to the file's end.
     */
    private class Sections(private val text: String, private val tree: ASTNode, private val shift: Int, private val top: Boolean, private val region: (ASTNode, Int) -> Unit) {
        private val parents = HashMap<ASTNode, ASTNode>()
        private val positions = HashMap<ASTNode, Int>()

        /** The last header the tree holds, in its order. */
        var last: ASTNode? = null
            private set

        /** Each header's section to the next of its level or higher; those of top-level headers only where [top]. */
        fun build() {
            index(tree)
            visit(tree)
        }

        private fun index(node: ASTNode) {
            for ((i, child) in node.children.withIndex()) {
                parents[child] = node
                positions[child] = i
                index(child)
            }
        }

        private fun visit(node: ASTNode) {
            if (isHeader(node)) {
                val container = generateSequence(parents[node]) { parents[it] }.firstOrNull { it.type in TRANSPARENT }
                if (container != null && (top || container !== tree)) section(container, node, node) { next -> before(next)?.let { region(node, it.endOffset) } }
                last = node
            }
            for (child in node.children) visit(child)
        }

        /** MarkdownPsiStructureUtil.processHeader, telling [next] of each header ending [restriction]'s section. */
        private fun section(container: ASTNode, restriction: ASTNode?, from: ASTNode?, next: (ASTNode) -> Unit) {
            val siblings = container.children
            val first = if (from == null) 0 else positions.getValue(from) + 1
            var maxContent: ASTNode? = null
            for (i in first until siblings.size) {
                val element = siblings[i]
                when {
                    element.type in TRANSPARENT && maxContent == null -> section(element, null, null, next)
                    isHeader(element) -> {
                        if (restriction != null && level(element.type) <= level(restriction.type)) {
                            next(element)
                            return
                        }
                        if (maxContent == null || level(element.type) <= level(maxContent.type)) maxContent = element
                    }
                }
            }
        }

        /** The sibling before [node] that is no line break. */
        private fun before(node: ASTNode): ASTNode? {
            val siblings = parents[node]?.children ?: return null
            val at = positions.getValue(node)
            for (i in at - 1 downTo 0) if (!(siblings[i].type == MarkdownTokenTypes.EOL && text.substring(siblings[i].startOffset, siblings[i].endOffset) == "\n")) return siblings[i]
            return null
        }

        /** [header], and before it among its siblings each header of a higher level than those after it. */
        fun hierarchy(header: ASTNode): List<ASTNode> {
            val siblings = parents[header]?.children ?: return listOf(header)
            val out = ArrayList<ASTNode>()
            var maxLevel = Int.MAX_VALUE
            for (i in positions.getValue(header) downTo 0) {
                val each = siblings[i]
                if (!isHeader(each)) continue
                if (maxLevel <= 1) break
                val level = level(each.type)
                if (level < maxLevel) {
                    maxLevel = level
                    out += each
                }
            }
            return out
        }
    }
}
