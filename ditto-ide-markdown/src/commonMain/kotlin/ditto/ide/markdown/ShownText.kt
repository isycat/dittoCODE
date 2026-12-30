package ditto.ide.markdown

import ditto.commonmark.ext.gfm.tables.TableCell
import ditto.commonmark.node.Code
import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.HardLineBreak
import ditto.commonmark.node.Heading
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.HtmlInline
import ditto.commonmark.node.IndentedCodeBlock
import ditto.commonmark.node.Node
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.SoftLineBreak
import ditto.ide.FindShown
import ditto.ide.code.CodeFind
import ditto.ide.code.FindQuery
import ditto.commonmark.node.Text as TextNode

/**
 * A document's words as [MarkdownLive] shows them with no caret in them, for Find: the text of each paragraph, heading,
 * table cell and code block on lines of its own, markup left out, what a collapsed section or another page of a table
 * holds included; and where in [source] each character of it stands.
 */
internal class ShownText(val source: String) {
    private class Run(val at: Int, val map: SourceMap) {
        val end: Int get() = at + map.length
    }

    private val shown = StringBuilder()
    private val runs = ArrayList<Run>()

    init {
        for (block in topBlocks(Markdown.parse(source))) block(block)
        // Footnotes show last, whatever they are written: runs are asked for by where they show and by where they stand.
    }

    val text: String = shown.toString()

    private val bySource: List<Run> = runs.sortedBy { it.map.sourceStart }

    /** The run holding shown offset [at]: the last that starts at or before it. */
    private fun runAt(at: Int): Run? {
        var low = 0
        var high = runs.size - 1
        var found: Run? = null
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (runs[mid].at <= at) {
                found = runs[mid]
                low = mid + 1
            } else high = mid - 1
        }
        return found
    }

    /** Where shown [from] to [to] stands in the source; null for nothing, and for words of two blocks. */
    fun sourceOf(from: Int, to: Int): IntRange? {
        if (to <= from) return null
        val run = runAt(from) ?: return null
        if (to > run.end) return null
        val start = run.map.toSource(from - run.at, after = true)
        val end = run.map.toSource(to - run.at)
        return if (end > start) start until end else null
    }

    /** The words shown for source [from] to [to], where one block holds them; null otherwise. */
    fun wordsOf(from: Int, to: Int): String? {
        var low = 0
        var high = bySource.size - 1
        var run: Run? = null
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (bySource[mid].map.sourceStart <= from) {
                run = bySource[mid]
                low = mid + 1
            } else high = mid - 1
        }
        if (run == null || to > run.map.sourceEnd) return null
        return text.substring(run.at + run.map.toDisplay(from), run.at + run.map.toDisplay(to)).takeIf { it.isNotEmpty() && '\n' !in it }
    }

    /** Adds the run [write] makes, its map's offsets counted from the run's start. */
    private inline fun run(write: (out: StringBuilder, map: SourceMap) -> Unit) {
        val out = StringBuilder()
        val map = SourceMap()
        write(out, map)
        if (out.isEmpty() || map.isEmpty) return
        if (shown.isNotEmpty()) shown.append('\n')
        runs += Run(shown.length, map)
        shown.append(out)
    }

    private fun block(node: Node) {
        when (node) {
            is AlertTitle -> run { out, map ->
                val from = startOf(node) ?: return
                val to = endOf(node) ?: return
                map.add(0, node.kind.title.length, from, to - from)
                out.append(node.kind.title)
            }
            is Paragraph, is Heading, is TableCell -> run { out, map -> for (child in childrenOf(node)) inline(child, out, map) }
            is FencedCodeBlock -> code(node, node.literal)
            is IndentedCodeBlock -> code(node, node.literal)
            is HtmlTable -> {
                for (member in node.members) if (member is HtmlBlock) html(member)
                for (row in node.rows) for (cell in row.cells) for (block in cell.blocks) if (block.sourceSpans.isNotEmpty() && block !is HtmlBlock) block(block)
            }
            // A table drawn of it shows its words, its source every line.
            is HtmlBlock -> if (!NotebookOutput.isMarker(node) && HtmlTables.shows(node.literal)) {
                if (HtmlTables.single(node) != null) html(node) else lines(node)
            }
            is Footnotes -> for (definition in node.definitions) for (child in childrenOf(definition)) block(child)
            else -> for (child in childrenOf(node)) block(child)
        }
    }

    private fun childrenOf(node: Node): Sequence<Node> = generateSequence(node.firstChild) { it.next }

    private fun inline(node: Node, out: StringBuilder, map: SourceMap) {
        when (node) {
            is TextNode -> add(node.literal, startOf(node), endOf(node), out, map)
            is Code -> {
                var from = startOf(node) ?: return
                var to = endOf(node) ?: return
                if (from < to && source[from] == '`') {
                    var ticks = 0
                    while (from + ticks < to && source[from + ticks] == '`') ticks++
                    from += ticks
                    to -= ticks
                }
                map.addText(out.length, node.literal, source, from, to, entities = false)
                out.append(node.literal)
            }
            is Emoji -> unit(node.characters, startOf(node), endOf(node), out, map)
            is SoftLineBreak -> unit(" ", endOf(node.previous), startOf(node.next), out, map)
            is HardLineBreak -> unit("\n", endOf(node.previous), startOf(node.next), out, map)
            is HtmlInline -> if (node.literal.startsWith("<br", ignoreCase = true)) unit("\n", startOf(node), endOf(node), out, map)
            else -> for (child in childrenOf(node)) inline(child, out, map)
        }
    }

    private fun add(literal: String, from: Int?, to: Int?, out: StringBuilder, map: SourceMap) {
        if (from == null || to == null) return
        map.addText(out.length, literal, source, from, to)
        out.append(literal)
    }

    private fun unit(characters: String, from: Int?, to: Int?, out: StringBuilder, map: SourceMap) {
        if (from == null || to == null) return
        map.add(out.length, characters.length, from, maxOf(0, to - from))
        out.append(characters)
    }

    /** A code block's lines, each where it is written, its fences and indentation left out. */
    private fun code(node: Node, literal: String) = run { out, map ->
        val spans = node.sourceSpans
        val fenced = node as? FencedCodeBlock
        val opening = if (fenced != null) spans.firstOrNull() else null
        val closed = fenced?.closingFenceLength != null && spans.size > 1
        val content = spans.drop(if (opening != null) 1 else 0).dropLast(if (closed) 1 else 0)
        val first = opening?.let { it.lineIndex + 1 } ?: content.firstOrNull()?.lineIndex ?: return
        val byLine = content.associateBy { it.lineIndex }
        var cursor = content.firstOrNull()?.inputIndex ?: return
        for ((index, line) in literal.removeSuffix("\n").split('\n').withIndex()) {
            val span = byLine[first + index]
            if (index > 0) {
                val next = span?.inputIndex ?: cursor
                map.add(out.length, 1, cursor, maxOf(0, next - cursor))
                out.append('\n')
            }
            if (span != null) {
                cursor = span.inputIndex + span.length
                map.addText(out.length, line, source, span.inputIndex, cursor, entities = false)
            }
            out.append(line)
        }
    }

    private fun lines(node: HtmlBlock) {
        for (span in node.sourceSpans) run { out, map ->
            map.add(0, span.length, span.inputIndex, span.length)
            out.append(source, span.inputIndex, span.inputIndex + span.length)
        }
    }

    /** An HTML table's own words: what stands between its tags, as written. A caret there shows the table's source. */
    private fun html(node: HtmlBlock) {
        for (span in node.sourceSpans) {
            var from = span.inputIndex
            val end = span.inputIndex + span.length
            fun words(to: Int) {
                if (source.substring(from, to).isNotBlank()) run { out, map ->
                    map.add(0, to - from, from, to - from)
                    out.append(source, from, to)
                }
            }
            for (tag in TAG.findAll(source.substring(from, end)).map { it.range }.toList()) {
                val start = span.inputIndex + tag.first
                words(start)
                from = span.inputIndex + tag.last + 1
            }
            words(end)
        }
    }

    private companion object {
        val TAG = Regex("<!--.*?-->|<[^>]*>")
    }
}

/**
 * Find in Markdown Live: searches the words as they show ([ShownText]), each match given as the source it stands on.
 * A match is replaced only where the source there is the shown words themselves: one with markup inside it (`**bo**ld`)
 * is left as written, as writing over it would take the markup with it.
 */
internal class LiveFind : FindShown {
    // The words of the text last asked of, so a changed query reads it once (bounded so huge files are never pinned).
    @kotlin.concurrent.Volatile
    private var read: ShownText? = null

    private fun read(source: String, cache: Boolean = true): ShownText {
        read?.takeIf { it.source == source }?.let { return it }
        val built = ShownText(source)
        if (cache) read = if (source.length <= MAX_CACHED_CHARS) built else null
        return built
    }

    override fun search(source: String, query: FindQuery): FindShown.Matches {
        val shown = read(source)
        val found = CodeFind.search(shown.text, query)
        val matches = ArrayList<Pair<IntRange, Int>>(found.size)
        for (i in 0 until found.size) shown.sourceOf(found.starts[i], found.ends[i])?.let { matches += it to i }
        matches.sortBy { it.first.first }
        val starts = IntArray(matches.size) { matches[it].first.first }
        val ends = IntArray(matches.size) { matches[it].first.last + 1 }
        return FindShown.Matches(CodeFind.Found(starts, ends, found.more, found.error)) { match, replacement ->
            val i = matches[match].second
            val words = shown.text.substring(found.starts[i], found.ends[i])
            if (source.substring(starts[match], ends[match]) != words) null
            else CodeFind.replacement(shown.text, query, found.starts[i], found.ends[i], replacement)
        }
    }

    override fun words(source: String, from: Int, to: Int): String? {
        val cached = read?.takeIf { it.source == source }
        return (cached ?: read(source, cache = read == null)).wordsOf(from, to)
    }

    private companion object {
        private const val MAX_CACHED_CHARS = 1 shl 20
    }
}
