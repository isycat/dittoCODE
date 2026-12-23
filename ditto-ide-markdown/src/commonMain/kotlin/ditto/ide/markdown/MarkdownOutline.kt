package ditto.ide.markdown

import androidx.compose.ui.graphics.Color
import ditto.ide.StructureNode
import ditto.ide.code.Place

/**
 * A Markdown text's headings as a tree, for File Structure: ATX (`#` to `######`) and setext (a line under `===` or
 * `---`) headings, as CommonMark reads them, none inside a fenced code block; each holds the headings of deeper levels
 * after it until one of its own level or higher. Its mark is its level.
 */
object MarkdownOutline {
    private val TINT = Color(0xFF8AB4FF)

    private class Heading(val level: Int, val name: String, val line: Int, val column: Int) {
        val children = ArrayList<Heading>()
        var end = line
    }

    fun of(text: String): List<StructureNode> {
        val lines = text.split('\n').map { it.removeSuffix("\r") }
        val headings = ArrayList<Heading>()
        var fence: String? = null
        for ((i, line) in lines.withIndex()) {
            val indent = line.length - line.trimStart(' ').length
            val trimmed = line.trimStart(' ')
            if (indent < 4) {
                val marker = trimmed.takeWhile { it == '`' }.ifEmpty { trimmed.takeWhile { it == '~' } }
                if (fence != null) {
                    if (marker.length >= fence.length && marker[0] == fence[0] && trimmed.substring(marker.length).isBlank()) fence = null
                    continue
                }
                if (marker.length >= 3 && !(marker[0] == '`' && '`' in trimmed.substring(marker.length))) {
                    fence = marker
                    continue
                }
                val hashes = trimmed.takeWhile { it == '#' }.length
                if (hashes in 1..6 && (trimmed.length == hashes || trimmed[hashes] == ' ' || trimmed[hashes] == '\t')) {
                    val name = trimmed.substring(hashes).trim().let(::withoutClosing).let { if (it.all { c -> c == '#' }) "" else it }
                    headings += Heading(hashes, name, i, if (name.isEmpty()) indent else line.indexOf(name, indent + hashes))
                    continue
                }
                // A setext heading: a paragraph's line under which `===` or `---` stands alone.
                val under = trimmed.trimEnd()
                if (i > 0 && under.isNotEmpty() && (under.all { it == '=' } || under.all { it == '-' })) {
                    val before = lines[i - 1]
                    val text = before.trim()
                    val beforeIndent = before.length - before.trimStart(' ').length
                    if (text.isNotEmpty() && beforeIndent < 4 && headings.lastOrNull()?.line != i - 1 && !startsBlock(text)) {
                        headings += Heading(if (under[0] == '=') 1 else 2, text, i - 1, beforeIndent)
                    }
                }
            }
        }
        // Nested by level, each running to the line before the next of its level or higher.
        val roots = ArrayList<Heading>()
        val open = ArrayList<Heading>()
        for (heading in headings) {
            while (open.isNotEmpty() && open.last().level >= heading.level) open.removeAt(open.lastIndex).end = heading.line - 1
            (open.lastOrNull()?.children ?: roots) += heading
            open += heading
        }
        for (heading in open) heading.end = lines.lastIndex
        fun node(heading: Heading): StructureNode = StructureNode(
            heading.name, null, heading.level.toString(), TINT, Place(heading.line, heading.column), Place(heading.line, 0),
            Place(heading.end, lines[heading.end].length), heading.children.map(::node),
        )
        return roots.map(::node)
    }

    /** A heading's [text] without the hashes that close it (`## Name ##`), which white space sets apart. */
    private fun withoutClosing(text: String): String {
        fun space(c: Char) = c == ' ' || c in '\t'..'\r'
        val name = text.trimEnd('#')
        return if (name.length < text.length && name.isNotEmpty() && space(name.last())) name.trimEnd(::space) else text
    }

    /** Whether a line starts a block a setext underline cannot make a heading of: a list item, a quote, a heading. */
    private fun startsBlock(line: String): Boolean =
        line.startsWith('>') || line.startsWith('#') || Regex("""^([-+*]|\d{1,9}[.)])(\s|$)""").containsMatchIn(line)
}
