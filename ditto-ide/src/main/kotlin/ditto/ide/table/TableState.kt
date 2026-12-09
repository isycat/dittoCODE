package ditto.ide.table

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.FindQuery
import ditto.ide.code.Place
import ditto.ide.code.Selection
import toolkit.text.loc

/** A cell of the table as shown: its [row] (of those shown, below the header) and [column]. */
data class Cell(val row: Int, val column: Int)

/**
 * A delimiter-separated file shown as a table: which records show in what order (sorted, filtered, found), which
 * cells are selected, what is being typed into one. Its text stays the [editor]'s, which the table reads and writes:
 * every edit is one of the text's undo steps, shared with the source view.
 */
class TableState(val editor: CodeEditor, name: String) : AutoCloseable {
    val index = RecordIndex(editor.buffer, DelimitedFormat.of(name, editor.buffer) ?: DelimitedFormat.CSV)

    /** How its values are separated: found from the text and the file's name, or chosen by hand. */
    var format: DelimitedFormat by mutableStateOf(index.format)
        private set

    /** Reads the text again as [chosen] separates it. */
    fun chooseFormat(chosen: DelimitedFormat) {
        if (chosen == format) return
        index.format = chosen
        format = chosen
    }

    private var headerShown by mutableStateOf(false)

    /** Whether the first record names the columns: found from the text, as spreadsheets guess, and set by hand. */
    var header: Boolean
        get() = headerShown
        set(value) {
            headerShown = value
            sample()
        }

    /** Counts the times the text was read again whole (a reload, a new format), which works the rows out again. */
    var rebuilds by mutableIntStateOf(0)
        private set

    /** How many records the header takes: 1 or 0. */
    val headerRecords: Int get() = if (header && index.size > 0) 1 else 0

    var sort: TableSort? by mutableStateOf(null)

    /** What each column's filter field holds, by column. */
    val filters = mutableStateMapOf<Int, String>()

    /** Whether the filter fields show, one under each column's name. */
    var filtering by mutableStateOf(false)

    var findShown by mutableStateOf(false)
        private set
    var find by mutableStateOf(FindQuery(""))

    /** What find sought when it was closed, given back as it opens again. */
    private var lastFind = FindQuery("")

    /** Opens find, with what it sought before; closing it puts the matches away and shows every row again. */
    fun showFind(shown: Boolean) {
        if (shown == findShown) {
            if (shown) findOpened++
            return
        }
        findShown = shown
        if (shown) {
            if (find.text.isEmpty()) find = lastFind
            findOpened++
        } else {
            lastFind = find
            find = FindQuery("")
            onlyMatching = false
        }
    }

    /** Whether only rows with a cell the find query matches show. */
    var onlyMatching by mutableStateOf(false)

    /** Counts the times find was opened, so its field takes the keyboard each time. */
    var findOpened by mutableIntStateOf(0)

    /** What is shown, sorted, filtered and found, once worked out; null while every record shows as written and nothing is sought. */
    var rows: TableRows? by mutableStateOf(null)
        private set

    /** Whether [rows] is being worked out for what was asked last. */
    var working by mutableStateOf(false)
        internal set

    /** Counts the changes to which records there are, so what is drawn follows. */
    var structure by mutableLongStateOf(0)
        private set

    /** The cell the keyboard is on, and the other corner of the cells selected. */
    var caret by mutableStateOf(Cell(0, 0))
    var anchor by mutableStateOf(Cell(0, 0))

    /** The cell being typed into, and its text; null where none is. */
    var editing: Cell? by mutableStateOf(null)
        private set
    var editText by mutableStateOf("")
    /** Where the caret goes as editing starts: at the end, or after the first character typed. */
    var editFresh = false
        private set

    var scrollX by mutableFloatStateOf(0f)
    var scrollY by mutableFloatStateOf(0f)

    /** Widths the person gave columns by dragging their edges, in pixels, by column. */
    val widths = mutableStateMapOf<Int, Float>()

    /** How many columns the widest record seen has. */
    var columns by mutableIntStateOf(1)
        private set

    /** Which columns hold numbers, from a sample: drawn right-aligned and summed. */
    var numeric: BooleanArray = BooleanArray(0)
        private set

    /** Each column's width to fit its name and the sample's values, in characters. */
    var fitted: IntArray by mutableStateOf(IntArray(0))
        private set

    /** Counts the times the table asked to bring the caret into view. */
    var reveals by mutableIntStateOf(0)
        private set

    private val structural = index.listen { from, removed, inserted -> restructured(from, removed, inserted) }

    init {
        headerShown = guessHeader()
        sample()
    }

    /** How many rows show below the header. */
    val rowCount: Int get() {
        structure
        return rows?.order?.size ?: maxOf(0, index.size - headerRecords)
    }

    /** The record row [row] shows. */
    fun recordOf(row: Int): Int = rows?.order?.getOrNull(row) ?: (row + headerRecords)

    /** The row showing [record], or -1 where it does not show. */
    fun rowOf(record: Int): Int {
        val order = rows?.order ?: return if (record >= headerRecords && record < index.size) record - headerRecords else -1
        for (i in order.indices) if (order[i] == record) return i
        return -1
    }

    /** The name over [column]: the header's value, or a spreadsheet's letters where there is no header. */
    fun columnName(column: Int): String {
        if (header && index.size > 0) index.value(0, column)?.let { return it }
        return letters(column)
    }

    /** Notes the records from [first] to [last] shown, widening the table where one has more values than any before. */
    fun seen(first: Int, last: Int) {
        var widest = columns
        for (row in first..last) widest = maxOf(widest, index.values(recordOf(row)).size)
        if (widest > columns) {
            columns = widest
            fit()
        }
    }

    /** Reads the first records for how many columns there are and which hold numbers. */
    private fun sample() {
        val records = minOf(index.size, SAMPLE)
        var widest = 1
        val numbers = IntArray(256)
        val filled = IntArray(256)
        for (record in headerRecords until records) {
            val values = index.values(record)
            if (values.size > widest) widest = values.size
            for (column in 0 until minOf(values.size, 256)) {
                val value = values[column].trim()
                if (value.isEmpty()) continue
                filled[column]++
                if (value.toDoubleOrNull() != null) numbers[column]++
            }
        }
        if (header && index.size > 0) widest = maxOf(widest, index.values(0).size)
        columns = widest
        numeric = BooleanArray(widest) { it < 256 && filled[it] > 0 && numbers[it] * 10 >= filled[it] * 9 }
        fit()
    }

    /** Fits each column to its name and the sample's values. */
    private fun fit() {
        val widths = IntArray(columns) { MIN_CHARS }
        for (record in 0 until minOf(index.size, SAMPLE)) {
            val values = index.values(record)
            for (c in 0 until minOf(values.size, widths.size)) {
                // A name has room for the sort arrow beside it.
                val shown = displayLength(values[c]) + if (record == 0 && header) 2 else 0
                if (shown > widths[c]) widths[c] = minOf(MAX_CHARS, shown)
            }
        }
        if (!header) for (c in widths.indices) widths[c] = maxOf(widths[c], letters(c).length + 2)
        fitted = widths
    }

    /**
     * Whether the first record looks like names: none of its values a number while the column below holds numbers,
     * or each of its values different from every value below it in a sample, as spreadsheets and pandas guess.
     */
    private fun guessHeader(): Boolean {
        if (index.size < 2) return false
        val first = index.values(0)
        if (first.any { it.isEmpty() }) return false
        if (first.any { it.trim().toDoubleOrNull() != null }) return false
        val below = (1 until minOf(index.size, SAMPLE)).map { index.values(it) }
        // A column of numbers under a name says header at once.
        for (column in first.indices) if (below.isNotEmpty() && below.all { row -> row.getOrNull(column)?.trim()?.toDoubleOrNull() != null }) return true
        return first.indices.all { column -> below.none { row -> row.getOrNull(column) == first[column] } }
    }

    /** Puts [made] in place as what shows. */
    internal fun shown(made: TableRows?) {
        rows = made
        structure++
        clampCaret()
    }

    /** Whether anything asks for rows other than every record as written. */
    val reordered: Boolean get() = sort != null || filters.values.any { it.isNotBlank() } || find.text.isNotEmpty()

    private fun restructured(from: Int, removed: Int, inserted: Int) {
        val current = rows
        if (current != null) {
            val delta = inserted - removed
            val kept = minOf(removed, inserted)
            val order = current.order
            val out = IntArray(order.size + maxOf(0, delta))
            var count = 0
            var placed = kept == 0
            for (record in order) {
                when {
                    record < from -> out[count++] = record
                    record >= from + removed -> out[count++] = record + delta
                    record - from < kept -> {
                        out[count++] = record
                        // Records the edit added show after the last it kept, until rows are worked out again.
                        if (record - from == kept - 1) {
                            for (added in from + kept until from + inserted) out[count++] = added
                            placed = true
                        }
                    }
                }
            }
            // Where that record is not shown (filtered out), or the edit kept none, they show last.
            if (!placed || kept == 0) for (added in from + kept until from + inserted) out[count++] = added
            val matches = current.matches.filter { (it ushr 32).toInt() < from }.toLongArray()
            rows = TableRows(out.copyOf(count), matches, current.error)
        }
        // Read again whole (a reload, a new format): what the sample said may have changed, and the rows are worked out again.
        if (from == 0 && inserted == index.size) {
            sample()
            rebuilds++
        }
        structure++
        clampCaret()
    }

    private fun clampCaret() {
        val last = maxOf(0, rowCount - 1)
        if (caret.row > last) caret = caret.copy(row = last)
        if (anchor.row > last) anchor = anchor.copy(row = last)
    }

    /** The cells selected, from the top left to the bottom right corner. */
    val selected: Pair<Cell, Cell> get() = Cell(minOf(caret.row, anchor.row), minOf(caret.column, anchor.column)) to Cell(maxOf(caret.row, anchor.row), maxOf(caret.column, anchor.column))

    fun select(cell: Cell, extend: Boolean = false) {
        val clamped = Cell(cell.row.coerceIn(0, maxOf(0, rowCount - 1)), cell.column.coerceIn(0, maxOf(0, columns - 1)))
        caret = clamped
        if (!extend) anchor = clamped
        reveals++
    }

    /** The value shown in [cell], or "" where its record has no such field. */
    fun valueAt(cell: Cell): String {
        if (cell.row !in 0 until rowCount) return ""
        return index.value(recordOf(cell.row), cell.column) ?: ""
    }

    /** Starts typing into the caret's cell: with its value, or, given [typed], replacing it with that. */
    fun startEditing(typed: String? = null) {
        if (editor.readOnly || rowCount == 0) return
        // A key typed quickly after the one that started typing, before the field had the keyboard, goes on the end.
        if (editing != null) {
            if (typed != null) editText += typed
            return
        }
        editing = caret
        editText = typed ?: valueAt(caret)
        editFresh = typed != null
    }

    /** Stops typing into a cell, writing what was typed where [commit]. */
    fun stopEditing(commit: Boolean) {
        val cell = editing ?: return
        editing = null
        if (commit && editText != valueAt(cell)) setValues(mapOf(cell to editText), "Edit cell".loc)
    }

    /**
     * Writes [values] into their cells as one undo step named [title]: each field replaced in the text with the file's
     * quoting, and records too short for a column given empty fields up to it.
     */
    fun setValues(values: Map<Cell, String>, title: String, appended: List<List<String>> = emptyList()): Boolean {
        if (editor.readOnly) return false
        val replacements = ArrayList<CodeEditor.Replacement>()
        if (appended.isNotEmpty()) replacements += appendRecords(appended)
        values.entries.groupBy { recordOf(it.key.row) }.forEach { (record, cells) ->
            if (record >= index.size) return@forEach
            val spans = index.spans(record).second
            val beyond = cells.filter { it.key.column >= spans.size }.sortedBy { it.key.column }
            for ((cell, value) in cells) {
                if (cell.column >= spans.size) continue
                val span = spans[cell.column]
                replacements += CodeEditor.Replacement(span.start, span.end, format.encode(value, span.quoted))
            }
            if (beyond.isNotEmpty()) {
                // The record's end gets the fields it lacks, empty up to each value given.
                val end = spans.last().end
                val added = StringBuilder()
                var column = spans.size
                for ((cell, value) in beyond) {
                    while (column <= cell.column) {
                        added.append(format.separator)
                        if (column == cell.column) added.append(format.encode(value))
                        column++
                    }
                }
                replacements += CodeEditor.Replacement(end, end, added.toString())
            }
        }
        if (replacements.isEmpty()) return false
        val caretPlace = replacements.minOf { it.from }
        return editor.change(EditKind.OTHER, replacements, listOf(Selection(caretPlace)), title)
    }

    /** The selected cells as tab-separated text, as spreadsheets copy them. */
    fun copied(): String {
        val (from, to) = selected
        return (from.row..to.row).joinToString("\n") { row ->
            val values = index.values(recordOf(row))
            (from.column..to.column).joinToString("\t") { DelimitedFormat.TSV.encode(values.getOrElse(it) { "" }) }
        }
    }

    /** The change adding [records] after the last record, each as long as the widest. */
    private fun appendRecords(records: List<List<String>>): CodeEditor.Replacement {
        val text = records.joinToString("") { values -> "\n" + format.record(values + List(maxOf(0, columns - values.size)) { "" }) }
        if (index.size == 0) return CodeEditor.Replacement(Place.START, Place.START, text.removePrefix("\n"))
        val last = index.lastLine(index.size - 1)
        val end = Place(last, editor.buffer.lineLength(last))
        return CodeEditor.Replacement(end, end, text)
    }

    /**
     * Writes [text] (tab-separated, as spreadsheets copy cells) into the cells from the caret on, as one undo step;
     * rows past the last are added, where the rows show as written (not sorted or filtered).
     */
    fun paste(text: String) {
        val buffer = ditto.ide.code.TextBuffer(text.removeSuffix("\n").removeSuffix("\r"))
        val block = RecordIndex(buffer, DelimitedFormat.TSV).use { records -> (0 until records.size).map { records.values(it).toList() } }
        if (block.isEmpty()) return
        val (from, _) = selected
        val values = HashMap<Cell, String>()
        val appended = ArrayList<List<String>>()
        for ((r, row) in block.withIndex()) {
            if (from.row + r >= rowCount) {
                if (rows == null) appended += List(from.column) { "" } + row
                continue
            }
            for ((c, value) in row.withIndex()) values[Cell(from.row + r, from.column + c)] = value
        }
        setValues(values, "Paste".loc, appended)
    }

    /** Adds an empty row below the caret's, or the first where there is none, and puts the caret in it. */
    fun addRow() {
        if (editor.readOnly) return
        val empty = format.record(List(columns) { "" })
        if (index.size == 0) {
            editor.change(EditKind.OTHER, listOf(CodeEditor.Replacement(Place.START, Place.START, empty)), listOf(Selection(Place.START)), "Add row".loc)
            select(Cell(0, 0))
            return
        }
        val record = if (rowCount == 0) index.size - 1 else recordOf(caret.row)
        val last = index.lastLine(record)
        val end = Place(last, editor.buffer.lineLength(last))
        editor.change(EditKind.OTHER, listOf(CodeEditor.Replacement(end, end, "\n" + empty)), listOf(Selection(Place(last + 1, 0))), "Add row".loc)
        val row = rowOf(record + 1)
        if (row >= 0) select(Cell(row, caret.column))
    }

    /** Takes away the rows the selection covers, as one undo step. */
    fun deleteRows() {
        if (editor.readOnly || rowCount == 0) return
        val (from, to) = selected
        val records = (from.row..to.row).map(::recordOf).filter { it < index.size }.sorted()
        if (records.isEmpty()) return
        // Runs of records next to each other go as one range, so no two ranges overlap.
        val replacements = ArrayList<CodeEditor.Replacement>()
        var start = 0
        while (start < records.size) {
            var end = start
            while (end + 1 < records.size && records[end + 1] == records[end] + 1) end++
            val a = records[start]
            val b = records[end]
            replacements += when {
                b + 1 < index.size -> CodeEditor.Replacement(Place(index.firstLine(a), 0), Place(index.firstLine(b + 1), 0), "")
                a > 0 -> {
                    // The last records go with the line break before them.
                    val before = index.lastLine(a - 1)
                    val last = index.lastLine(b)
                    CodeEditor.Replacement(Place(before, editor.buffer.lineLength(before)), Place(last, editor.buffer.lineLength(last)), "")
                }
                else -> CodeEditor.Replacement(Place.START, Place(index.lastLine(b), editor.buffer.lineLength(index.lastLine(b))), "")
            }
            start = end + 1
        }
        editor.change(EditKind.OTHER, replacements, listOf(Selection(replacements.minOf { it.from })), "Delete {count} row".loc(records.size, "Delete {count} rows"))
        select(Cell(from.row, caret.column))
    }

    /** Empties the selected cells. */
    fun clear() {
        val (from, to) = selected
        val values = HashMap<Cell, String>()
        for (row in from.row..to.row) {
            val count = index.values(recordOf(row)).size
            for (column in from.column..minOf(to.column, count - 1)) values[Cell(row, column)] = ""
        }
        setValues(values, "Clear cells".loc)
    }

    /** The cell the text's caret is in, selected, as the source view gives way to the table. */
    fun followCaret() {
        if (index.size == 0) return
        val place = editor.primary.caret
        val record = index.recordAt(place.line)
        val spans = index.spans(record).second
        val column = spans.indexOfFirst { place >= it.start && place <= it.end }.takeIf { it >= 0 } ?: 0
        val row = rowOf(record)
        select(Cell(if (row < 0) 0 else row, column))
    }

    /** Puts the text's caret at the start of the caret cell's value, as the table gives way to the source view. */
    fun placeCaret() {
        if (rowCount == 0 || index.size == 0) return
        val record = recordOf(caret.row)
        val spans = index.spans(record).second
        val place = spans.getOrNull(caret.column)?.valueStart ?: spans.lastOrNull()?.end ?: Place(index.firstLine(record), 0)
        editor.selectOne(place)
        editor.reveal(centre = true)
    }

    /** The cells, of the find query's matches, after [from] in the order shown ([forward]) or before it, wrapping round. */
    fun nextMatch(from: Cell, forward: Boolean): Cell? {
        val found = rows ?: return null
        if (found.matches.isEmpty()) return null
        val count = rowCount
        val columns = columns
        var row = from.row
        var column = from.column
        for (step in 0..count) {
            val record = recordOf(row)
            if (found.anyIn(record)) {
                val range: IntProgression = if (forward) (column + 1) until columns else (column - 1) downTo 0
                for (c in range) if (found.matches(record, c)) return Cell(row, c)
            }
            row = if (forward) (row + 1) % count else (row - 1 + count) % count
            column = if (forward) -1 else columns
        }
        return null
    }

    /** How many cells match the find query, and which of them the caret is on (1 up), 0 where none. */
    fun matchPosition(): Pair<Int, Int> {
        val found = rows ?: return 0 to 0
        val record = recordOf(caret.row)
        val at = java.util.Arrays.binarySearch(found.matches, TableRows.pack(record, caret.column))
        if (at < 0) return found.matches.size to 0
        // Counted in the order the rows show: the matches of the rows above, then those left of the caret in its row.
        val before = found.matchesBefore(caret.row) ?: return found.matches.size to 0
        var inRow = 0
        var i = at - 1
        while (i >= 0 && (found.matches[i] ushr 32).toInt() == record) {
            inRow++
            i--
        }
        return found.matches.size to before + inRow + 1
    }

    /** The count of the selected cells that are not empty, and the sum of those that are numbers, as spreadsheets show. */
    fun selectionSums(): Triple<Int, Int, Double> {
        val (from, to) = selected
        val cells = (to.row - from.row + 1).toLong() * (to.column - from.column + 1)
        if (cells > STATS_LIMIT) return Triple(-1, 0, 0.0)
        var filled = 0
        var numbers = 0
        var sum = 0.0
        for (row in from.row..to.row) {
            val values = index.values(recordOf(row))
            for (column in from.column..to.column) {
                val value = values.getOrNull(column)?.trim() ?: continue
                if (value.isEmpty()) continue
                filled++
                value.toDoubleOrNull()?.let {
                    numbers++
                    sum += it
                }
            }
        }
        return Triple(filled, numbers, sum)
    }

    override fun close() {
        structural.close()
        index.close()
    }

    companion object {
        /** How many records are read to guess the header, the columns and their widths. */
        const val SAMPLE = 200

        /** The most cells the selection's sums are worked out over as it changes. */
        const val STATS_LIMIT = 20_000L

        /** The fewest and most characters wide a column is made to fit its values. */
        const val MIN_CHARS = 3
        const val MAX_CHARS = 48

        /** How many characters wide [value] shows, wide (East Asian) characters as two. */
        fun displayLength(value: String): Int {
            var n = 0
            for (c in value) n += if (c.code in 0x1100..0xFFDC && Character.UnicodeScript.of(c.code).let { it == Character.UnicodeScript.HAN || it == Character.UnicodeScript.HIRAGANA || it == Character.UnicodeScript.KATAKANA || it == Character.UnicodeScript.HANGUL }) 2 else 1
            return n
        }

        /** A column's letters as spreadsheets name it: A to Z, then AA. */
        fun letters(column: Int): String {
            var n = column + 1
            val out = StringBuilder()
            while (n > 0) {
                val r = (n - 1) % 26
                out.append('A' + r)
                n = (n - 1) / 26
            }
            return out.reverse().toString()
        }
    }
}
