package ditto.ide.markdown

import ditto.commonmark.ext.gfm.tables.TableBlock
import ditto.commonmark.ext.gfm.tables.TableCell
import ditto.commonmark.ext.gfm.tables.TableRow
import ditto.commonmark.node.Node
import ditto.commonmark.node.SourceSpan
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

    private val DELIMITER_CELL = Regex(""":?-+:?""")

    /**
     * How much of [line] comes before its row, where a quote or a list item holds the table: quote marks, and before a
     * table's [header] a list item's marker with white space after it. Read by hand, as is a delimiter row: a pattern
     * that repeats a group goes a call deeper for each, and thousands of them end a native program.
     */
    internal fun outside(line: String, header: Boolean = false): Int {
        fun blank(from: Int): Int {
            var i = from
            while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
            return i
        }
        var at = blank(0)
        while (at < line.length) {
            var end = at
            when {
                line[at] == '>' -> { at = blank(at + 1); continue }
                !header -> return at
                line[at] == '-' || line[at] == '*' || line[at] == '+' -> end++
                else -> {
                    while (end < line.length && line[end] in '0'..'9') end++
                    if (end - at !in 1..9 || end >= line.length || line[end] != '.' && line[end] != ')') return at
                    end++
                }
            }
            val next = blank(end)
            if (next == end) return at
            at = next
        }
        return at
    }

    /** Whether [line] has a pipe between two cells at [at]: one after a backslash is a cell's text. */
    private fun wall(line: String, at: Int): Boolean = line[at] == '|' && (at == 0 || line[at - 1] != '\\')

    /** The pipe-bounded interior of each cell on [line] (`a + 1 until b`). */
    private fun cellSpans(line: String): List<IntRange> {
        val pipes = line.indices.filter { wall(line, it) }
        val lead = line.indexOfFirst { it != ' ' && it != '\t' }
        val bounds = ArrayList<Int>()
        if (pipes.isEmpty() || pipes.first() != lead) bounds += lead.coerceAtLeast(0) - 1
        bounds += pipes
        val trimmedEnd = line.trimEnd().length
        if (pipes.isEmpty() || pipes.last() != trimmedEnd - 1) bounds += trimmedEnd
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
        fun row(i: Int) = i in 0 until buffer.lineCount && buffer.line(i).contains('|')
        if (!row(line)) return null
        var first = line
        while (row(first - 1)) first--
        var last = line
        while (row(last + 1)) last++
        // A header, then the delimiter row.
        val header = (first..last).firstOrNull { it + 1 <= last && delimits(buffer.line(it + 1)) } ?: return null
        if (line < header || MarkdownFences.inside(buffer, line)) return null
        return header..last
    }

    private fun delimits(line: String): Boolean = delimiterRow(line.substring(outside(line)))

    /** Whether [row] is a table's delimiter row: `---`, `:--:` in each cell, with or without a pipe at either end. */
    internal fun delimiterRow(row: String): Boolean {
        if ('-' !in row) return false
        fun space(c: Char) = c == ' ' || c in '\t'..'\r'
        return row.trim(::space).removePrefix("|").removeSuffix("|").split('|').all { DELIMITER_CELL.matches(it.trim(::space)) }
    }

    fun key(editor: CodeEditor, key: Key): Boolean {
        if (editor.selections.size != 1) return false
        val buffer = editor.buffer
        val caret = editor.primary.caret
        val table = tableAround(buffer, caret.line) ?: return false
        if (caret.line == table.first + 1) return false
        // The rows alone, and what stands before each in a quote or a list item, which stays as it is.
        val before = table.map { buffer.line(it).substring(0, outside(buffer.line(it), header = it == table.first)) }.toMutableList()
        val lines = table.mapIndexed { index, line -> buffer.line(line).substring(before[index].length) }.toMutableList()
        var row = caret.line - table.first
        val spans = cellSpans(lines[row])
        var column = spans.indexOfLast { it.first <= caret.column - before[row].length }.coerceAtLeast(0)
        val count = cells(lines.first()).size
        // Where the live view shows the rows in another order, the next row is the next it shows; the body's begin after the delimiter row.
        val shown = (editor.rows as? LiveState)?.tables?.at(buffer.offsetOf(caret))?.takeIf { it.count == lines.size - 2 }
        fun beside(by: Int): Int = if (shown == null) row + by else shown.rowBeside(if (row == 0) -1 else row - 2, by).let { if (it < 0) 0 else it + 2 }
        when (key) {
            Key.NEXT -> if (column + 1 < count) column++ else { column = 0; row = beside(1) }
            Key.PREVIOUS -> if (column > 0) column-- else if (row > 0) { column = count - 1; row = beside(-1) } else return true
            Key.DOWN -> row = beside(1)
        }
        // The delimiter row has no cells to stop in.
        if (row == 1) row = if (key == Key.PREVIOUS) 0 else 2
        if (row >= lines.size) {
            lines += "|" + "  |".repeat(count)
            before += before.last()
        }
        // A row may have fewer cells than the header: it gets those up to the one the caret goes to.
        val missing = column + 1 - cells(lines[row]).size
        if (missing > 0) lines[row] = lines[row].trimEnd().let { if (wall(it, it.lastIndex)) it else "$it |" } + "  |".repeat(missing)
        val rows = lines.joinToString("\n")
        val target = (MarkdownTableFormat.format(rows).getOrNull() ?: rows).split('\n')
        val range = cells(target[row]).getOrNull(column) ?: return false
        val from = Place(table.first, 0)
        val to = Place(table.last, buffer.line(table.last).length)
        val line = table.first + row
        val start = Place(line, before[row].length + range.first)
        val at = if (range.isEmpty()) Selection(start) else Selection(start, Place(line, before[row].length + range.last + 1))
        val text = target.withIndex().joinToString("\n") { (index, made) -> before[index] + made }
        return editor.change(EditKind.OTHER, listOf(CodeEditor.Replacement(from, to, text)), listOf(at), title = "Table cell".loc)
    }

    /**
     * Sets right where cells and what is in them stand in [text], which the live view edits by: a cell written with nothing
     * between its pipes (`||`) gets its place, which the parser gives none, and what follows an escaped pipe (`\|`) in a
     * cell is moved past the backslash, which the parser takes out before it reads the cell and does not count.
     */
    internal fun place(document: Node, text: String) {
        var node: Node? = document.firstChild
        while (node != null) {
            if (node is TableRow) placeCells(node, text)
            else if (node is TableBlock || node.parent is TableBlock || node.firstChild is ditto.commonmark.node.Block) place(node, text)
            node = node.next
        }
    }

    private fun placeCells(row: TableRow, text: String) {
        val cells = generateSequence(row.firstChild) { it.next }.filterIsInstance<TableCell>().toList()
        for (cell in cells) placePipes(cell, text)
        if (cells.none { it.sourceSpans.isEmpty() }) return
        val at = row.sourceSpans.firstOrNull() ?: return
        val spans = cellSpans(text.substring(at.inputIndex, at.inputIndex + at.length))
        for ((index, cell) in cells.withIndex()) {
            if (cell.sourceSpans.isNotEmpty()) continue
            val span = spans.getOrNull(index) ?: break
            cell.addSourceSpan(SourceSpan.of(at.lineIndex, at.columnIndex + span.first, at.inputIndex + span.first, 0))
        }
    }

    private fun placePipes(cell: TableCell, text: String) {
        val at = cell.sourceSpans.firstOrNull() ?: return
        val source = text.substring(at.inputIndex, at.inputIndex + at.length)
        if ("\\|" !in source) return
        // Where each character the parser read begins in the cell, and where the last ends.
        val places = ArrayList<Int>(source.length + 1)
        var next = 0
        while (next < source.length) {
            places += next
            next += if (source.startsWith("\\|", next)) 2 else 1
        }
        places += source.length
        fun visit(node: Node) {
            node.sourceSpans = node.sourceSpans.map { span ->
                val from = span.inputIndex - at.inputIndex
                val start = places[from.coerceIn(places.indices)]
                val end = places[(from + span.length).coerceIn(places.indices)]
                SourceSpan.of(span.lineIndex, at.columnIndex + start, at.inputIndex + start, end - start)
            }
            generateSequence(node.firstChild) { it.next }.forEach(::visit)
        }
        generateSequence(cell.firstChild) { it.next }.forEach(::visit)
    }

    /**
     * What [asked], typed, pasted, cut or deleted at [selection], changes in the drawn table whose header is line
     * [header]: a cell's text, never the pipes between cells. A pipe put in is written `\|` and a line break `<br>`; what
     * is taken out over several cells empties them; with nothing selected, only the caret's own cell is [deleted][deletes]
     * from. Null where nothing changes; [asked] itself where [selection] does not begin and end in cells.
     */
    internal fun fitted(buffer: TextBuffer, header: Int, selection: Selection, asked: CodeEditor.Replacement, deletes: Boolean): CodeEditor.Replacement? {
        val columns = buffer.line(header).let { cellSpans(it.substring(outside(it, header = true))).size }
        fun cellAt(place: Place): IntRange? {
            if (place.line == header + 1) return null
            val line = buffer.line(place.line)
            val before = outside(line, header = place.line == header)
            return cellSpans(line.substring(before)).take(columns).map { it.first + before..it.last + before }.firstOrNull { place.column in it.first..it.last + 1 }
        }
        val cell = cellAt(selection.start) ?: return asked
        cellAt(selection.end) ?: return asked
        var from = asked.from
        var to = asked.to
        if (selection.empty && deletes) {
            // The space after the opening pipe and before the closing one stay.
            val caret = selection.caret
            val line = buffer.line(caret.line)
            val low = if (!cell.isEmpty() && line[cell.first] == ' ') cell.first + 1 else cell.first
            val high = if (!cell.isEmpty() && line[cell.last] == ' ') cell.last else cell.last + 1
            from = Place(caret.line, minOf(caret.column, if (from.line < caret.line) low else maxOf(from.column, low)))
            to = Place(caret.line, maxOf(caret.column, if (to.line > caret.line) high else minOf(to.column, high)))
            if (from == to) return null
        } else if (from != selection.start || to != selection.end) return asked
        if (from < to) {
            // An escaped pipe is one character of the text.
            fun escaped(place: Place) = place.column > 0 && buffer.line(place.line).let { it.getOrNull(place.column) == '|' && !wall(it, place.column) }
            if (escaped(from)) from = Place(from.line, from.column - 1)
            if (escaped(to)) to = Place(to.line, to.column + 1)
        }
        val walls = walls(buffer, header, from, to)
        // Marks put round a selection of several cells leave them as they are.
        if (asked.selectFrom != null && walls.isNotEmpty()) return asked
        val before = buffer.line(from.line).substring(0, from.column)
        fun written(text: String): String {
            val out = StringBuilder()
            for (c in text) when {
                c == '\n' -> out.append("<br>")
                c == '|' && (if (out.isEmpty()) before.lastOrNull() else out.last()) != '\\' -> out.append("\\|")
                else -> out.append(c)
            }
            return out.toString()
        }
        val text = asked.text.trimEnd('\n')
        val put = written(text)
        // A backslash at the cell's end would escape the pipe that closes it.
        val apart = if (walls.isEmpty() && put.endsWith('\\') && buffer.line(to.line).getOrNull(to.column) == '|') " " else ""
        fun inPut(at: Int) = written(text.take(at)).length
        return CodeEditor.Replacement(from, to, put + apart + walls, asked.caretAt?.let(::inPut) ?: put.length, asked.selectFrom?.let(::inPut))
    }

    /** The rows from [from] to [to] with their cells empty: the pipes, the line breaks and the delimiter row alone; empty within one cell. */
    private fun walls(buffer: TextBuffer, header: Int, from: Place, to: Place): String {
        val out = StringBuilder()
        for (number in from.line..to.line) {
            val line = buffer.line(number)
            if (number > from.line) out.append('\n')
            if (number == header + 1) {
                out.append(line)
                continue
            }
            val row = outside(line, header = number == header)
            if (number > from.line) out.append(line, 0, row)
            val start = if (number == from.line) from.column else row
            val end = if (number == to.line) to.column else line.length
            for (at in start until end) if (wall(line, at)) out.append(if (at == row) "| " else " | ")
            if (number < to.line) while (out.endsWith(' ')) out.setLength(out.length - 1)
        }
        if (out.endsWith(' ') && buffer.line(to.line).getOrNull(to.column) == ' ') out.setLength(out.length - 1)
        return out.toString()
    }
}
