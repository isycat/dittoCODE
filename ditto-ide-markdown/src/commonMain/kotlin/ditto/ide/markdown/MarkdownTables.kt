package ditto.ide.markdown

import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.TextBuffer

import ditto.ide.markdown.MarkdownTableFormat
import toolkit.text.loc

/**
 * Keys in a Markdown table, as Markdown All in One and Typora have them: Tab goes to the next cell (a new row after the
 * last), Shift+Tab to the one before, Enter to the cell below (a new row under the last); the table is laid out again
 * (as its formatter lays it out) as the caret leaves the row.
 */
object MarkdownTables {
    enum class Key { NEXT, PREVIOUS, DOWN }

    private val DELIMITER = Regex("""^\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?\s*$""")

    /** The pipe-bounded interior of each cell on [line] (`a + 1 until b`). */
    private fun cellSpans(line: String): List<IntRange> {
        val pipes = ArrayList<Int>()
        var i = 0
        while (i < line.length) {
            when (line[i]) {
                '\\' -> i++
                '|' -> pipes += i
            }
            i++
        }
        val lead = line.indexOfFirst { it != ' ' && it != '\t' }
        val bounds = ArrayList<Int>()
        if (pipes.isEmpty() || pipes.first() != lead) bounds += lead.coerceAtLeast(0) - 1
        bounds += pipes
        if (line.trimEnd().lastOrNull() != '|' || pipes.isEmpty()) bounds += line.trimEnd().length
        return bounds.zipWithNext { a, b -> (a + 1) until b }
    }

    /** The cells of [line] as the ranges of their text, white space left out (an empty cell sits one space after its opening pipe). */
    internal fun cells(line: String): List<IntRange> = cellSpans(line).map { span ->
        val a = span.first
        val b = span.last + 1
        var from = a
        var to = b
        while (from < to && line[from].isWhitespace()) from++
        while (to > from && line[to - 1].isWhitespace()) to--
        if (from == to) {
            val inside = (a + 1).coerceAtMost(b)
            inside until inside
        } else {
            from until to
        }
    }

    /** Where the table around [line] runs (first row..last row), or null where it is in none. */
    private fun tableAround(buffer: TextBuffer, line: Int): IntRange? {
        fun row(i: Int) = i in 0 until buffer.lineCount && buffer.line(i).isNotBlank() && buffer.line(i).contains('|')
        if (!row(line)) return null
        var first = line
        while (row(first - 1)) first--
        var last = line
        while (row(last + 1)) last++
        // A header, then the delimiter row.
        val header = (first..last).firstOrNull { it + 1 <= last && DELIMITER.matches(buffer.line(it + 1)) && buffer.line(it + 1).contains('-') } ?: return null
        if (line < header) return null
        return header..last
    }

    fun key(editor: CodeEditor, key: Key): Boolean {
        if (editor.selections.size != 1) return false
        val buffer = editor.buffer
        val caret = editor.primary.caret
        val table = tableAround(buffer, caret.line) ?: return false
        if (caret.line == table.first + 1) return false
        val spans = cellSpans(buffer.line(caret.line))
        var column = spans.indexOfLast { it.first <= caret.column }.coerceAtLeast(0)
        val count = cells(buffer.line(table.first)).size
        var row = caret.line - table.first
        val lines = (table.first..table.last).map { buffer.line(it) }.toMutableList()
        when (key) {
            Key.NEXT -> if (column + 1 < count) column++ else { column = 0; row++ }
            Key.PREVIOUS -> if (column > 0) column-- else if (row > 0) { column = count - 1; row-- } else return true
            Key.DOWN -> row++
        }
        // The delimiter row has no cells to stop in.
        if (row == 1) row = if (key == Key.PREVIOUS) 0 else 2
        if (row >= lines.size) {
            val indent = lines.first().takeWhile { it == ' ' || it == '\t' }
            lines += indent + "|" + "  |".repeat(count)
        }
        val before = lines.joinToString("\n")
        val formatted = MarkdownTableFormat.format(before).getOrNull() ?: before
        val target = formatted.split('\n')
        val range = cells(target[row]).getOrNull(column) ?: return false
        val from = Place(table.first, 0)
        val to = Place(table.last, buffer.line(table.last).length)
        val select = Selection(Place(table.first + row, range.first), Place(table.first + row, range.last + 1))
        val at = if (range.isEmpty()) Selection(Place(table.first + row, range.first)) else select
        return editor.change(EditKind.OTHER, listOf(CodeEditor.Replacement(from, to, formatted)), listOf(at), title = "Table cell".loc)
    }
}
