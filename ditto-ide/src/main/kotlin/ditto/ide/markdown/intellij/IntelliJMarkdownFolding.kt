// Ported from IntelliJ IDEA's Markdown plugin (MarkdownFoldingBuilder, MarkdownPsiStructureUtil), intellij-community
// idea/253.30387.90 (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.markdown.intellij

import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.parser.MarkdownParser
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
    override fun regions(given: CharSequence): List<FoldRegion> {
        val text = given.toString()
        val tree = MarkdownParser(IntelliJMarkdown.flavour).parse(MarkdownElementTypes.MARKDOWN_FILE, text, parseInlines = true)
        val out = ArrayList<FoldRegion>()
        val lineStarts = ArrayList<Int>().apply {
            add(0)
            for (i in text.indices) if (text[i] == '\n') add(i + 1)
        }
        fun lineOf(offset: Int): Int {
            var lo = 0
            var hi = lineStarts.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (lineStarts[mid] <= offset) lo = mid else hi = mid - 1
            }
            return lo
        }
        fun textOf(node: ASTNode) = text.substring(node.startOffset, node.endOffset)
        fun placeholder(node: ASTNode): String {
            val shown = shorten(textOf(node))
            return NAMES[node.type]?.let { "{kind}: {text}".loc("kind" to it.loc, "text" to shown) } ?: shown
        }
        // A region of [node] from [start] to [end], where it lies across lines.
        fun add(node: ASTNode, start: Int = node.startOffset, end: Int = node.endOffset) {
            // Front matter starts folded, as IntelliJ's settings have it.
            if (lineOf(start) != lineOf(end - 1)) out += FoldRegion(start, end, placeholder(node), collapsedByDefault = node.type == IntelliJTypes.FRONT_MATTER_HEADER)
        }
        fun visit(node: ASTNode, parent: ASTNode?) {
            when (node.type) {
                IntelliJTypes.FRONT_MATTER_HEADER -> add(node)
                MarkdownElementTypes.UNORDERED_LIST, MarkdownElementTypes.ORDERED_LIST ->
                    if (parent?.type == MarkdownElementTypes.LIST_ITEM) add(parent) else add(node)
                MarkdownElementTypes.LINK_DESTINATION ->
                    out += FoldRegion(node.startOffset, node.endOffset, "...", collapsedByDefault = node.endOffset - node.startOffset > 10)
                MarkdownElementTypes.PARAGRAPH ->
                    if (!(parent?.type == MarkdownElementTypes.BLOCK_QUOTE && parent.children.count { it.type == MarkdownElementTypes.PARAGRAPH } <= 1)) add(node)
                GFMElementTypes.TABLE, MarkdownElementTypes.BLOCK_QUOTE, MarkdownElementTypes.CODE_FENCE -> add(node)
            }
            // A paragraph in a block quote of one paragraph is passed by with what it holds, as IntelliJ's visitor returns.
            if (node.type == MarkdownElementTypes.PARAGRAPH && parent?.type == MarkdownElementTypes.BLOCK_QUOTE &&
                parent.children.count { it.type == MarkdownElementTypes.PARAGRAPH } <= 1
            ) return
            for (child in node.children) visit(child, node)
        }
        visit(tree, null)
        Sections(text, tree) { header, end -> out += FoldRegion(header.startOffset, end, placeholder(header)) }.build()
        // A table of contents, between two `<!-- TOC -->` blocks at the top level, as IntelliJ makes one: folded at first.
        val marks = tree.children.filter { node ->
            node.type == MarkdownElementTypes.HTML_BLOCK && node.children.firstOrNull()?.let { it.type == MarkdownTokenTypes.HTML_BLOCK_CONTENT && textOf(it) == TOC } == true
        }
        for (i in 0 until marks.size / 2) out += FoldRegion(marks[2 * i].startOffset, marks[2 * i + 1].endOffset, "table of contents".loc, collapsedByDefault = true)
        // One region a range, the first made: IntelliJ's folding model takes no second of the same range (a nested list's
        // item, where its list is all of it).
        return out.distinctBy { it.start to it.end }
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

    private fun isHeader(node: ASTNode) = level(node.type) in 1..6

    /** Containers a section's search looks into: lists, list items and block quotes (the structure view's lists unshown). */
    private val TRANSPARENT = setOf(MarkdownElementTypes.MARKDOWN_FILE, MarkdownElementTypes.UNORDERED_LIST, MarkdownElementTypes.ORDERED_LIST, MarkdownElementTypes.LIST_ITEM, MarkdownElementTypes.BLOCK_QUOTE)

    /**
     * Each header's section (HeaderRegionsBuildingVisitor over MarkdownPsiStructureUtil.processContainer): to the end of
     * what comes before the next header, among its container's, of its level or higher; the last header's, and those it
     * lies under, to the file's end.
     */
    private class Sections(private val text: String, private val tree: ASTNode, private val region: (ASTNode, Int) -> Unit) {
        private val parents = HashMap<ASTNode, ASTNode>()
        private var last: ASTNode? = null

        fun build() {
            index(tree)
            visit(tree)
            last?.let { header ->
                // To the file's end, its last line breaks with it: IntelliJ's own tree ends with them as white space, which
                // it does not step back over as it steps back over a line break (measured: `# A\n\ntext\n\n` folds to 11).
                tree.children.lastOrNull()?.let { fileEnd -> for (each in hierarchy(header)) region(each, fileEnd.endOffset) }
            }
        }

        private fun index(node: ASTNode) {
            for (child in node.children) {
                parents[child] = node
                index(child)
            }
        }

        private fun visit(node: ASTNode) {
            if (isHeader(node)) {
                val container = generateSequence(parents[node]) { parents[it] }.firstOrNull { it.type in TRANSPARENT }
                if (container != null) section(container, node, node) { next -> before(next)?.let { region(node, it.endOffset) } }
                last = node
            }
            for (child in node.children) visit(child)
        }

        /** MarkdownPsiStructureUtil.processHeader, telling [next] of each header ending [restriction]'s section. */
        private fun section(container: ASTNode, restriction: ASTNode?, from: ASTNode?, next: (ASTNode) -> Unit) {
            val siblings = container.children
            val first = if (from == null) 0 else siblings.indexOf(from) + 1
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
            val at = siblings.indexOf(node)
            for (i in at - 1 downTo 0) if (!(siblings[i].type == MarkdownTokenTypes.EOL && text.substring(siblings[i].startOffset, siblings[i].endOffset) == "\n")) return siblings[i]
            return null
        }

        /** [header], and before it among its siblings each header of a higher level than those after it. */
        private fun hierarchy(header: ASTNode): List<ASTNode> {
            val siblings = parents[header]?.children ?: return listOf(header)
            val out = ArrayList<ASTNode>()
            var maxLevel = Int.MAX_VALUE
            for (i in siblings.indexOf(header) downTo 0) {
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
