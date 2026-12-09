package ditto.ide.structure

import org.commonmark.node.AbstractVisitor
import org.commonmark.node.Code
import org.commonmark.node.Heading
import org.commonmark.node.HtmlInline
import org.commonmark.node.Text
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser

/**
 * Markdown's structure as VS Code's Outline gives it: the headings (ATX and setext), each under the nearest heading of a
 * lower level before it, covering the text up to the next heading of its level or lower.
 */
object MarkdownStructure : StructureProvider {
    private val parser: Parser = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build()

    private class Found(val level: Int, val name: String, val start: Int, val nameStart: Int, val nameEnd: Int)

    override fun structure(text: CharSequence, name: String): List<StructureNode> {
        val headings = ArrayList<Found>()
        parser.parse(withoutFrontMatter(text)).accept(object : AbstractVisitor() {
            override fun visit(heading: Heading) {
                val span = heading.sourceSpans.firstOrNull() ?: return
                val words = StringBuilder()
                heading.accept(object : AbstractVisitor() {
                    override fun visit(t: Text) { words.append(t.literal) }
                    override fun visit(code: Code) { words.append(code.literal) }
                    override fun visit(html: HtmlInline) { words.append(html.literal) }
                })
                val start = span.inputIndex
                // The heading's words on its first line, after its `#`s.
                var nameStart = start
                while (nameStart < start + span.length && (text[nameStart] == '#' || text[nameStart] == ' ' || text[nameStart] == '\t')) nameStart++
                var nameEnd = start + span.length
                while (nameEnd > nameStart && (text[nameEnd - 1] == ' ' || text[nameEnd - 1] == '\t')) nameEnd--
                // A closing run of `#`s, which CommonMark takes only after a space (`# C#` keeps its `#`).
                var closing = nameEnd
                while (closing > nameStart && text[closing - 1] == '#') closing--
                if (closing < nameEnd && (closing == nameStart || text[closing - 1] == ' ' || text[closing - 1] == '\t')) {
                    nameEnd = closing
                    while (nameEnd > nameStart && (text[nameEnd - 1] == ' ' || text[nameEnd - 1] == '\t')) nameEnd--
                }
                headings += Found(heading.level, words.toString().trim(), start, nameStart, maxOf(nameStart, nameEnd))
            }
        })
        return nest(headings, 0, headings.size, text.length)
    }

    /**
     * [text] with the YAML front matter at its top (`---` to `---` or `...`) blanked, its offsets kept: VS Code's Outline
     * and GitHub take it as metadata, not as a setext heading.
     */
    private fun withoutFrontMatter(text: CharSequence): String {
        val source = text.toString()
        if (!source.startsWith("---\n") && !source.startsWith("---\r\n")) return source
        var at = source.indexOf('\n') + 1
        while (at in 1 until source.length) {
            val lineEnd = source.indexOf('\n', at).let { if (it < 0) source.length else it }
            val line = source.substring(at, lineEnd).trimEnd('\r')
            if (line == "---" || line == "...") {
                return buildString(source.length) {
                    for (i in 0 until lineEnd) append(if (source[i] == '\n' || source[i] == '\r') source[i] else ' ')
                    append(source, lineEnd, source.length)
                }
            }
            at = lineEnd + 1
        }
        return source
    }

    /** The headings from [from] to [to] as nodes, each holding those of a higher level after it. */
    private fun nest(headings: List<Found>, from: Int, to: Int, end: Int): List<StructureNode> {
        val out = ArrayList<StructureNode>()
        var i = from
        while (i < to) {
            val heading = headings[i]
            var next = i + 1
            while (next < to && headings[next].level > heading.level) next++
            val nodeEnd = if (next < to) headings[next].start else end
            val children = nest(headings, i + 1, next, nodeEnd)
            out += StructureNode(heading.name, StructureKind.HEADING, heading.start, nodeEnd, heading.nameStart, heading.nameEnd, "H${heading.level}", children)
            i = next
        }
        return out
    }
}
