package ditto.ide.markdown

import ditto.commonmark.ext.footnotes.FootnoteDefinition
import ditto.commonmark.ext.gfm.strikethrough.Strikethrough
import ditto.commonmark.internal.util.Html5Entities
import ditto.commonmark.node.BlockQuote
import ditto.commonmark.node.Code
import ditto.commonmark.node.CustomBlock
import ditto.commonmark.node.Document
import ditto.commonmark.node.Emphasis
import ditto.commonmark.node.Heading
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.HtmlInline
import ditto.commonmark.node.Link
import ditto.commonmark.node.ListBlock
import ditto.commonmark.node.ListItem
import ditto.commonmark.node.Node
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.SoftLineBreak
import ditto.commonmark.node.SourceSpan
import ditto.commonmark.node.StrongEmphasis
import ditto.commonmark.node.Text
import ditto.ide.code.SpellRegions

/**
 * A collapsible section (`<details>`) as GitHub reads one: its [head], the Markdown and HTML between its tags, and its
 * closing tag ([DetailsTail]), its children in order. It stands [open] where its tag says so. [key] tells it from the
 * document's others.
 */
internal class HtmlDetails(val open: Boolean, val key: String) : CustomBlock() {
    val head: DetailsHead get() = firstChild as DetailsHead

    /** What it shows when open: the blocks after its head and before its closing tag, HTML tables made of theirs. */
    val body: List<Node> by lazy { HtmlTables.group(generateSequence(head.next) { it.next }.filter { it !is DetailsTail }.toList()) }
}

/** A section's opening tag and its summary, whose blocks are its children: none where it has no summary, which reads "Details". */
internal class DetailsHead : CustomBlock()

/** A section's closing tag. */
internal class DetailsTail : CustomBlock()

/** Finds a document's collapsible sections and moves the blocks between their tags into them. */
internal object DetailsReader {
    private val SECTION = Regex("<!--[\\s\\S]*?-->|<(/?)(details|summary)(?=[\\s>/])([^>]*)>", RegexOption.IGNORE_CASE)
    private val OPEN = Regex("(?:^|\\s)open(?=$|[\\s=/])", RegexOption.IGNORE_CASE)
    private val BLOCKS = Regex("<(/?)(p|div|ul|ol|li|dl|dt|dd|h[1-6]|hr|center|section|blockquote|pre)(?=[\\s>/])[^>]*>", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<(/?)([A-Za-z][A-Za-z0-9-]*)(\\s[^>]*)?/?>")
    private val HREF = Regex("\\shref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(?:#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[A-Za-z][A-Za-z0-9]{1,31});")

    private fun tags(html: String): Sequence<MatchResult> = SECTION.findAll(html).filter { it.groupValues[2].isNotEmpty() }
    private fun MatchResult.closes() = groupValues[1] == "/"
    private fun MatchResult.details() = groupValues[2].equals("details", ignoreCase = true)

    /** How many sections [html] leaves open: those it opens less those it closes. */
    fun depth(html: String): Int = tags(html).filter { it.details() }.sumOf { tag -> if (tag.closes()) -1 else 1 }

    /** Makes the sections of [document], read from [source], and of the lists and quotes in it. One not closed stays HTML. */
    fun group(document: Node, source: String) {
        if (document !is Document || !source.contains("<details", ignoreCase = true)) return
        group(document, source, HashMap())
    }

    /** An HTML block's text, each of its characters knowing where in the source it stands. */
    private class Html(val spans: List<SourceSpan>, val text: String) {
        constructor(block: HtmlBlock, source: String) : this(
            block.sourceSpans, block.sourceSpans.joinToString("\n") { source.substring(it.inputIndex, it.inputIndex + it.length) },
        )

        /** The source spans of [from] to [to] of the text, one a line. */
        fun spans(from: Int, to: Int): List<SourceSpan> {
            val out = ArrayList<SourceSpan>()
            var at = 0
            for (span in spans) {
                val a = maxOf(from, at)
                val b = minOf(to, at + span.length)
                if (a < b) out += SourceSpan.of(span.lineIndex, span.columnIndex + a - at, span.inputIndex + a - at, b - a)
                at += span.length + 1
            }
            return out
        }
    }

    /** A section being read: its tag's own spans and its summary's, then what it holds. */
    private class Frame(val open: Boolean, val headSpans: ArrayList<SourceSpan>, val name: String) {
        val summary = ArrayList<Node>()
        val body = ArrayList<Node>()
        var inSummary = false
        var summaryRead = false
    }

    private fun group(container: Node, source: String, names: HashMap<String, Int>) {
        val kids = generateSequence(container.firstChild) { it.next }.toList()
        for (kid in kids) if (kid is ListBlock || kid is ListItem || kid is BlockQuote) group(kid, source, names)
        val html = kids.filterIsInstance<HtmlBlock>().associateWith { Html(it, source) }
        // Which tags open and close a section, each with the other: one with no other is left as it is.
        val paired = HashSet<Pair<HtmlBlock, Int>>()
        val waiting = ArrayList<Pair<HtmlBlock, Int>>()
        for ((block, read) in html) for (tag in tags(read.text)) if (tag.details()) {
            // A section begins a block of its own: one inside other HTML is that HTML's.
            if (!tag.closes()) {
                if (waiting.isNotEmpty() || startsSection(read.text)) waiting += block to tag.range.first
            } else waiting.removeLastOrNull()?.let {
                paired += it
                paired += block to tag.range.first
            }
        }
        if (paired.isEmpty()) return
        for (kid in kids) kid.unlink()
        val sections = paired.mapTo(HashSet()) { it.first }
        val out = ArrayList<Node>()
        val frames = ArrayList<Frame>()
        fun put(node: Node) {
            val frame = frames.lastOrNull()
            if (frame == null) out += node else if (frame.inSummary) {
                frame.summary += node
                frame.headSpans += node.sourceSpans
            } else frame.body += node
        }
        for (kid in kids) {
            if (kid is FootnoteDefinition) {
                // GitHub gathers these at the document's end, wherever they stand.
                out += kid
                continue
            }
            // In a section, its summary's tag may stand in a block without the section's own.
            if (kid !in sections && (frames.isEmpty() || kid !is HtmlBlock || tags(html.getValue(kid).text).none())) {
                put(kid)
                continue
            }
            val read = html.getValue(kid as HtmlBlock)
            val text = read.text
            var at = 0
            fun loose(to: Int) {
                if (to > at) for (node in blocks(read, at, to)) put(node)
            }
            for (tag in tags(text)) {
                val start = tag.range.first
                val end = tag.range.last + 1
                val frame = frames.lastOrNull()
                if (tag.details()) {
                    if (kid to start !in paired) continue
                    loose(start)
                    if (tag.closes()) {
                        frames.removeLast()
                        put(section(frame!!, read.spans(start, end), names))
                    } else frames += Frame(OPEN.containsMatchIn(tag.groupValues[3]), ArrayList(read.spans(start, end)), tag.value)
                } else {
                    // Its first summary is its own; a second is text.
                    if (frame == null || frame.summaryRead || tag.closes() != frame.inSummary) continue
                    if (!tag.closes() && frame.body.isNotEmpty()) continue
                    if (tag.closes()) {
                        val before = frame.summary.size
                        val spans = frame.headSpans.size
                        loose(start)
                        // The text's own spans go under the tags', which run on over it.
                        if (frame.summary.size > before) while (frame.headSpans.size > spans) frame.headSpans.removeLast()
                        frame.headSpans += read.spans(at, end)
                        frame.inSummary = false
                        frame.summaryRead = true
                    } else {
                        loose(start)
                        frame.headSpans += read.spans(at, end)
                        frame.inSummary = true
                    }
                }
                at = end
            }
            loose(text.length)
        }
        for (node in out) container.appendChild(node)
    }

    /** Whether [html] begins with a section's tag. */
    private fun startsSection(html: String) = tags(html).firstOrNull()?.let { it.details() && !it.closes() && html.substring(0, it.range.first).isBlank() } == true

    private fun section(frame: Frame, tail: List<SourceSpan>, names: HashMap<String, Int>): HtmlDetails {
        val head = DetailsHead().apply { sourceSpans = joined(frame.headSpans) }
        for (node in frame.summary) head.appendChild(node)
        val name = frame.name + frame.summary.joinToString { words(it) }
        val count = names.getOrPut(name) { 0 }
        names[name] = count + 1
        val details = HtmlDetails(frame.open, "$count $name")
        details.appendChild(head)
        for (node in frame.body) details.appendChild(node)
        details.appendChild(DetailsTail().apply { sourceSpans = tail })
        details.sourceSpans = listOfNotNull(head.sourceSpans.firstOrNull()) + tail
        return details
    }

    private fun words(node: Node): String = when (node) {
        is Text -> node.literal
        is Code -> node.literal
        else -> generateSequence(node.firstChild) { it.next }.joinToString("") { words(it) }
    }

    /** [spans] in order, those that meet on a line made one. */
    private fun joined(spans: List<SourceSpan>): List<SourceSpan> {
        val out = ArrayList<SourceSpan>()
        for (span in spans) {
            val last = out.lastOrNull()
            if (last != null && last.lineIndex == span.lineIndex) out[out.lastIndex] = SourceSpan.of(last.lineIndex, last.columnIndex, last.inputIndex, maxOf(last.length, span.inputIndex + span.length - last.inputIndex))
            else out += span
        }
        return out
    }

    /** The blocks of the HTML from [from] to [to]: a paragraph for each run of text, a heading for a heading's; an HTML table left as it is. */
    private fun blocks(html: Html, from: Int, to: Int): List<Node> {
        val part = html.text.substring(from, to)
        if (part.isBlank()) return emptyList()
        if (part.contains("<table", ignoreCase = true) || part.contains("</table", ignoreCase = true)) return listOf(HtmlBlock().apply {
            literal = part
            sourceSpans = html.spans(from, to)
        })
        val out = ArrayList<Node>()
        var at = from
        var level = 0
        fun flush(until: Int) {
            var a = at
            var b = until
            while (a < b && html.text[a].isWhitespace()) a++
            while (b > a && html.text[b - 1].isWhitespace()) b--
            if (a == b) return
            val block = if (level > 0) Heading().also { it.level = level } else Paragraph()
            block.sourceSpans = html.spans(a, b)
            inlines(html, a, b, block)
            out += block
        }
        for (tag in BLOCKS.findAll(part)) {
            flush(from + tag.range.first)
            at = from + tag.range.last + 1
            val name = tag.groupValues[2]
            level = if (tag.groupValues[1].isEmpty() && name.length == 2 && name[1] in '1'..'6') name[1] - '0' else 0
        }
        flush(to)
        return out
    }

    /** Puts the text of [html], of no known source, in [block]. */
    fun inline(html: String, block: Node) = inlines(Html(emptyList(), html), 0, html.length, block)

    /** Puts the text of [html] from [from] to [to] in [block], its tags the Markdown they mean where they mean one. */
    private fun inlines(html: Html, from: Int, to: Int, block: Node) {
        val text = html.text
        class Open(val name: String, val node: Node, val start: Int)
        val open = ArrayList<Open>()
        fun into() = open.lastOrNull()?.node ?: block
        fun words(a: Int, b: Int) {
            var at = a
            while (at < b) {
                val end = text.indexOf('\n', at).let { if (it < 0 || it > b) b else it }
                // White space at a line's either end is the line break's.
                var first = at
                var last = end
                if (at > a) while (first < last && text[first].isWhitespace()) first++
                if (end < b) while (last > first && text[last - 1].isWhitespace()) last--
                if (first < last) into().appendChild(Text(ENTITY.replace(text.substring(first, last)) { Html5Entities.entityToString(it.value) }).apply { sourceSpans = html.spans(first, last) })
                if (end < b) into().appendChild(SoftLineBreak())
                at = end + 1
            }
        }
        fun close(at: Int) {
            val done = open.removeLast()
            done.node.sourceSpans = html.spans(done.start, at)
        }
        var at = from
        for (tag in TAG.findAll(SpellRegions.upToLast(text.substring(from, to), '>'))) {
            val start = from + tag.range.first
            val end = from + tag.range.last + 1
            if (start < at) continue
            words(at, start)
            at = end
            val name = tag.groupValues[2].lowercase()
            if (tag.groupValues[1] == "/") {
                if (open.any { it.name == name }) while (true) {
                    val last = open.last().name == name
                    close(if (last) end else start)
                    if (last) break
                } else into().appendChild(HtmlInline().apply { literal = tag.value; sourceSpans = html.spans(start, end) })
                continue
            }
            if (name == "code") {
                val until = text.indexOf("</code>", end, ignoreCase = true)
                if (until in end..to) {
                    at = until + "</code>".length
                    into().appendChild(Code(ENTITY.replace(text.substring(end, until)) { Html5Entities.entityToString(it.value) }.replace('\n', ' ')).apply { sourceSpans = html.spans(start, at) })
                    continue
                }
            }
            val node = when (name) {
                "b", "strong" -> StrongEmphasis()
                "i", "em" -> Emphasis()
                "s", "del", "strike" -> Strikethrough(null)
                "a" -> HREF.find(tag.value)?.let { m -> Link(ENTITY.replace(m.groupValues.drop(1).joinToString("")) { Html5Entities.entityToString(it.value) }, null) }
                else -> null
            }
            if (node == null) into().appendChild(HtmlInline().apply { literal = tag.value; sourceSpans = html.spans(start, end) })
            else {
                into().appendChild(node)
                open += Open(name, node, start)
            }
        }
        words(at, to)
        while (open.isNotEmpty()) close(to)
    }
}
