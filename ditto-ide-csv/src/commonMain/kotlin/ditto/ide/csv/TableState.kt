package ditto.ide.csv

import ditto.ide.code.parallelMap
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
import ditto.ide.code.TableSort
import ditto.ide.code.Unicode
import ditto.ide.code.clicked
import ditto.ide.csv.DelimitedLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import toolkit.text.loc

/** A cell of the table as shown: its [row] (of those shown, below the header) and [column]. */
data class Cell(val row: Int, val column: Int)

/**
 * A delimiter-separated file shown as a table: which records show in what order (sorted, filtered, found), which
 * cells are selected, what is being typed into one. Its text stays the [editor]'s, which the table reads and writes:
 * every edit is one of the text's undo steps, shared with the source view.
 */
class TableState(val editor: CodeEditor, val name: String) : AutoCloseable {
    val index = RecordIndex(editor.buffer, DelimitedFormat.of(name, editor.buffer) ?: DelimitedFormat.CSV)

    /** How its values are separated: found from the text and the file's name, or chosen by hand. */
    var format: DelimitedFormat by mutableStateOf(index.format)
        private set

    /** Reads the text again as [chosen] separates it. */
    fun chooseFormat(chosen: DelimitedFormat) {
        if (chosen == format) return
        index.format = chosen
        format = chosen
        colourColumns()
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

    /** The columns the rows sort by, the first deciding first; empty where they show as written. */
    var sort: List<TableSort> by mutableStateOf(emptyList())

    /**
     * Sorts by [column], as a click on its arrow does: up, down, then as written. Where [adding] (Shift held), the
     * column joins the columns sorted by, after them, or turns or leaves where it is one, as Excel and IntelliJ's
     * tables sort by several columns.
     */
    fun sortBy(column: Int, adding: Boolean = false) {
        sort = sort.clicked(column, adding)
    }

    /** What each column's filter field holds, by column. */
    val filters = mutableStateMapOf<Int, String>()

    /** Each column's value list, as Excel's autofilter: which of its values show, by column; none where all do. */
    val valueFilters = mutableStateMapOf<Int, ValueFilter>()

    /** Whether [column] is filtered, by what is typed for it or by its value list. */
    fun filtered(column: Int): Boolean = filters[column]?.isNotBlank() == true || valueFilters[column]?.all == false

    /** Whether any rows are held back: by a column's filter, or by find showing only the rows that match. */
    val holdsBack: Boolean get() = filters.values.any { it.isNotBlank() } || valueFilters.values.any { !it.all } || (onlyMatching && find.text.isNotEmpty())

    /** Shows [column]'s values whichever they are: what is typed for it and its value list put away. */
    fun clearFilter(column: Int) {
        filters.remove(column)
        valueFilters.remove(column)
    }

    /** Shows every row: every column's filters put away, and find's "only rows that match". */
    fun clearFilters() {
        filters.clear()
        valueFilters.clear()
        onlyMatching = false
    }

    /** Sets [column]'s value list to [filter], put away where it lets every value through. */
    fun filterValues(column: Int, filter: ValueFilter) {
        if (filter.all) valueFilters.remove(column) else valueFilters[column] = filter
    }

    /**
     * [column]'s distinct values and their counts in the rows the other columns' filters show, for its value list,
     * worked out off the UI thread; null where the text changed meanwhile.
     */
    suspend fun columnValues(column: Int): ColumnValues? {
        val records = index.snapshot()
        val header = headerRecords
        val typed = filters.toMap()
        val values = valueFilters.toMap()
        return withContext(Dispatchers.Default) {
            val job = coroutineContext
            TableRows.distinct(records, header, column, typed, values) { !job.isActive }
        }
    }

    /** What [column] is filtered by, in words: what is typed for it and its value list; empty where nothing is, or it does not read. */
    fun filterSaid(column: Int): String =
        listOfNotNull(filters[column]?.let(CellFilter::said), valueFilters[column]?.takeUnless { it.all }?.said).joinToString(", ")

    private var filterShown by mutableStateOf(false)

    /** Whether the filter panel shows; find's stands in the same place, so one closes as the other opens. */
    var filtering: Boolean
        get() = filterShown
        set(value) {
            if (value) showFind(false)
            filterShown = value
        }

    var findShown by mutableStateOf(false)
        private set
    var find by mutableStateOf(FindQuery(""))

    /** What find sought when it was closed, given back as it opens again. */
    private var lastFind = FindQuery("")

    /** Whether find shows its replace field too. */
    var replacing by mutableStateOf(false)

    /** What a replace puts in place of each match. */
    var replacement by mutableStateOf("")

    /**
     * Opens find, with what it sought before, and its replace field where [replace]; closing it puts the matches
     * away and shows every row again.
     */
    fun showFind(shown: Boolean, replace: Boolean = false) {
        if (shown) {
            replacing = replace
            filterShown = false
        }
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

    /** How many rows there are below the header, those filtered out too. */
    val totalRows: Int get() {
        structure
        return maxOf(0, index.size - headerRecords)
    }

    /** Whether the table shows other than the file holds, its sort and filters worked out, so they can be applied to it. */
    val appliable: Boolean get() = !editor.readOnly && busy == null && !working && (sort.isNotEmpty() || (holdsBack && rowCount < totalRows))

    /** Whether applying the view to the file is being asked about ([ApplyQuestion]). */
    var asksApply by mutableStateOf(false)
        private set

    /** Asks whether to apply the view to the file, a cell being typed into written first. */
    fun askApply() {
        stopEditing(commit = true)
        asksApply = true
    }

    fun dropApply() {
        asksApply = false
    }

    /**
     * Writes the file as the table shows it, as one undo step: its rows in the order they show, those filtered out deleted.
     * A row edited since it was filtered or sorted stays where it shows. False where nothing changed, or the text was
     * edited while it was worked out.
     */
    suspend fun applyView(): Boolean {
        asksApply = false
        return writeView(order = true, keep = true, displayed = rows?.order?.copyOf())
    }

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

    /** What an input method is composing for the caret's cell before it is typed into ([tableInput]); empty where nothing is. */
    var composing by mutableStateOf("")
    /** Where the caret goes as editing starts: at the end, or after the first character typed. */
    var editFresh = false
        private set

    var scrollX by mutableFloatStateOf(0f)
    var scrollY by mutableFloatStateOf(0f)

    /** Empty room over the header, scrolled away before the rows go under it, in pixels. */
    internal var topRoom = 0f

    /** How much of the rows is scrolled away under the header. */
    internal val rowsFrom: Float get() = maxOf(0f, scrollY - topRoom)

    /** Where the header stands. */
    internal val headTop: Float get() = maxOf(0f, topRoom - scrollY)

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

    /** [column]'s width to fit, in digits. */
    fun fittedChars(column: Int): Int = fitted.getOrElse(column) { MIN_CHARS }

    /** The source shows its columns in their colours, by the separator ([DelimitedLanguage]), unless another language was chosen for it. */
    private fun colourColumns() {
        if (editor.language === ditto.ide.code.Language.PLAIN || editor.language is DelimitedLanguage) editor.language = DelimitedLanguage.of(format.separator)
    }

    /** Counts the times the table asked to bring the caret into view. */
    var reveals by mutableIntStateOf(0)
        private set

    private val structural = index.listen { from, removed, inserted -> restructured(from, removed, inserted) }

    init {
        colourColumns()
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
        var wider: IntArray? = null
        for (row in first..last) {
            val values = index.values(recordOf(row))
            widest = maxOf(widest, values.size)
            // A value longer than its column's fit, from past the sample: the column widens to show it whole, never cut.
            for (c in 0 until minOf(values.size, fitted.size)) {
                val shown = minOf(MAX_CHARS, displayLength(values[c]))
                if (shown > (wider ?: fitted)[c]) (wider ?: fitted.copyOf().also { wider = it })[c] = shown
            }
        }
        if (widest > columns) {
            columns = widest
            fit()
        } else {
            wider?.let { fitted = it }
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
                // A name has room for the sort arrow, its place and the filter's funnel beside it.
                val shown = displayLength(values[c]) + if (record == 0 && header) NAME_ROOM else 0
                if (shown > widths[c]) widths[c] = minOf(MAX_CHARS, shown)
            }
        }
        if (!header) for (c in widths.indices) widths[c] = maxOf(widths[c], letters(c).length + NAME_ROOM)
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
    val reordered: Boolean get() = sort.isNotEmpty() || filters.values.any { it.isNotBlank() } || valueFilters.values.any { !it.all } || find.text.isNotEmpty()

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
        return write(replacements, title)
    }

    /**
     * Makes [replacements] (none overlapping) as one undo step named [title]. Many of them go as one change over the
     * lines they span ([merged]), so the text, its records and the rows shown follow once rather than once per field.
     */
    private fun write(replacements: List<CodeEditor.Replacement>, title: String): Boolean {
        if (replacements.isEmpty()) return false
        val caretPlace = replacements.minOf { it.from }
        val made = if (replacements.size <= MERGE_FROM) replacements else listOf(merged(replacements, editor.buffer::line))
        return editor.change(EditKind.OTHER, made, listOf(Selection(caretPlace)), title)
    }

    /**
     * Makes the change [make] works out from the records as they stand, off the UI thread, as one undo step named
     * [title]: a change to every record (a column added) that would stall the table where worked out on it. Only the
     * change itself is made here. Where the text was edited meanwhile, it is worked out again from the text as it is
     * now, or with [only] the revision it must be made of, not at all. False where nothing changed or another such change
     * is still being made.
     */
    private suspend fun rewrite(
        title: String, make: (RecordsSnapshot) -> List<CodeEditor.Replacement>, only: Long? = null, after: (() -> Unit)? = null,
    ): Boolean {
        if (editor.readOnly || busy != null) return false
        busy = title
        try {
            // Off the UI thread, one change (most: [merged]) is made whole there, its lines split ahead, from the records as they stood.
            fun work(records: RecordsSnapshot, ahead: Boolean): Made? {
                val replacements = make(records).filter { it.from != it.to || it.text.isNotEmpty() }
                if (replacements.isEmpty()) return null
                val caret = replacements.minOf { it.from }
                val made = if (replacements.size <= MERGE_FROM) replacements else listOf(merged(replacements, records::line))
                val one = made.singleOrNull()
                if (!ahead || one == null) return Made(caret, made, null)
                return Made(caret, made, ditto.ide.code.TextChange.ofLines(one.from, linesBetween(records, one.from, one.to), ditto.ide.code.TextChange.linesOf(one.text)))
            }
            for (attempt in 0 until OFF_THREAD_ATTEMPTS) {
                val revision = editor.buffer.revision
                if (only != null && revision != only) return false
                val records = index.snapshot()
                val worked = withContext(Dispatchers.Default) { work(records, ahead = true) } ?: return false
                if (editor.buffer.revision != revision) continue
                val change = worked.change
                if (change == null) return commitRewrite(title, worked, after, prepare = true)
                // The text's change and what goes with it (columns' filters and widths moving) undo as one step.
                val changed = editor.undo.group(title) {
                    val changed = editor.change(EditKind.OTHER, change, revision, listOf(Selection(worked.caret)), title)
                    if (changed) after?.invoke()
                    changed
                }
                if (changed) return true
            }
            // Edited each time it was worked out: worked out here, where the text cannot change under it.
            if (only != null && editor.buffer.revision != only) return false
            val made = work(index.snapshot(), ahead = false) ?: return false
            return commitRewrite(title, made, after, prepare = true)
        } finally {
            busy = null
        }
    }

    /** What [rewrite] works out: where the caret goes, the replacements, and where made ahead, the one change they make. */
    private class Made(val caret: Place, val replacements: List<CodeEditor.Replacement>, val change: ditto.ide.code.TextChange?)

    /** Makes [made]'s replacements on the UI thread as one undo step, their text split into lines ahead of undoing where [prepare]. */
    private suspend fun commitRewrite(title: String, made: Made, after: (() -> Unit)?, prepare: Boolean): Boolean {
        val textChanges = ArrayList<ditto.ide.code.TextChange>()
        val changed = editor.buffer.listen { textChanges += it }.use {
            editor.undo.group(title) {
                val changed = editor.change(EditKind.OTHER, made.replacements, listOf(Selection(made.caret)), title)
                if (changed) after?.invoke()
                changed
            }
        }
        // Its text split into lines ahead, off the interface's thread, so undoing and redoing it splits nothing there.
        if (prepare && changed && made.replacements.size == 1) withContext(Dispatchers.Default) { for (c in textChanges) c.prepare() }
        return changed
    }

    /** What a change to many records is doing while it is worked out ([rewrite]), for the status line; null where none is. */
    var busy: String? by mutableStateOf(null)
        private set

    /** The replacements [each] gives every record of [records], worked out side by side on every core, in record order. */
    private fun everyRecord(records: RecordsSnapshot, each: (record: Int, out: MutableList<CodeEditor.Replacement>) -> Unit): List<CodeEditor.Replacement> {
        val chunks = (records.size + CHUNK - 1) / CHUNK
        val parts = arrayOfNulls<List<CodeEditor.Replacement>>(chunks)
        parallelMap(chunks) { chunk ->
            val out = ArrayList<CodeEditor.Replacement>()
            for (record in chunk * CHUNK until minOf(records.size, (chunk + 1) * CHUNK)) each(record, out)
            parts[chunk] = out
        }
        val all = ArrayList<CodeEditor.Replacement>(parts.sumOf { it!!.size })
        for (part in parts) all += part!!
        return all
    }

    /** Adds an empty column at [at] (before the column there), in every record, as one undo step; the caret goes to it. */
    suspend fun addColumn(at: Int = caret.column + 1) {
        if (editor.readOnly || index.size == 0) return
        val separator = format.separator.toString()
        val added = rewrite("Add column".loc, { records ->
            everyRecord(records) { record, out ->
                val spans = records.spans(record).second
                if (at < spans.size) {
                    out += CodeEditor.Replacement(spans[at].start, spans[at].start, separator)
                } else if (!records.unclosed(record)) {
                    // A record shorter than the column gets the fields up to it (one whose quote is left open, none: they would go into its value).
                    val end = spans.last().end
                    out += CodeEditor.Replacement(end, end, separator.repeat(at - spans.size + 1))
                }
            }
        }) { shiftColumns(at, 1) }
        if (!added) return
        select(Cell(caret.row, at))
    }

    /** Takes away the columns the selection covers from every record, as one undo step. */
    suspend fun deleteColumns() {
        if (editor.readOnly || index.size == 0) return
        val (from, to) = selected
        val a = from.column
        val b = to.column
        val count = b - a + 1
        val deleted = rewrite("Delete {count} column".loc(count, "Delete {count} columns"), { records ->
            everyRecord(records) { record, out ->
                val spans = records.spans(record).second
                if (a >= spans.size) return@everyRecord
                val last = minOf(b, spans.size - 1)
                out += when {
                    // Each field goes with the separator after it, the last with the one before it, the only one alone.
                    last + 1 < spans.size -> CodeEditor.Replacement(spans[a].start, spans[last + 1].start, "")
                    a > 0 -> CodeEditor.Replacement(spans[a - 1].end, spans[last].end, "")
                    else -> CodeEditor.Replacement(spans[0].start, spans[last].end, "")
                }
            }
        }) { shiftColumns(b + 1, -count) }
        if (!deleted) return
        select(Cell(caret.row, minOf(a, columns - 1)))
    }

    /**
     * Writes the view to the file as one undo step: where [order], every record in the sort's order, those filtered out
     * too; where [keep], only the records that show, those filtered out deleted, in the file's order unless [order];
     * both, the file as the table shows it. The header stays first. A last record whose quote is left open stays last,
     * where it cannot take in the records after it. The view then shows the file as it now is, the sort and filters
     * written put away; undoing puts the text and them back. Worked out off the UI thread. False where nothing changed.
     * With [displayed], the records as the table shows them, those are written rather than the rows worked out anew.
     */
    suspend fun writeView(order: Boolean, keep: Boolean, displayed: IntArray? = null): Boolean {
        val sorting = if (order) sort else emptyList()
        if (editor.readOnly || index.size == 0 || (sorting.isEmpty() && !(keep && holdsBack))) return false
        val header = headerRecords
        val typed = if (keep) filters.toMap() else emptyMap()
        val values = if (keep) valueFilters.toMap() else emptyMap()
        val only = keep && onlyMatching && find.text.isNotEmpty()
        val query = if (only) find else FindQuery("")
        val before = viewState()
        fun written() {
            if (order) sort = emptyList()
            if (keep) clearFilters()
        }
        var unchanged = false
        val title = when {
            order && keep -> "Write the table as shown".loc
            order -> "Sort the file".loc
            else -> "Delete the rows filtered out".loc
        }
        // The rows as shown number the records of the text as it stands now, and of no later one.
        val of = displayed?.let { editor.buffer.revision }
        val changed = rewrite(title, { records ->
            val shown = displayed ?: TableRows.compute(records, header, typed, query, only, sorting, values)?.order ?: return@rewrite emptyList()
            val first = minOf(header, records.size)
            if (shown.size == records.size - first && shown.indices.all { shown[it] == first + it }) {
                unchanged = true
                return@rewrite emptyList()
            }
            val last = records.size - 1
            val open = records.unclosed(last)
            val out = StringBuilder()
            var any = false
            fun add(record: Int) {
                if (any) out.append('\n')
                any = true
                records.appendText(record, out)
            }
            for (record in 0 until first) add(record)
            var openShown = false
            for (record in shown) if (open && record == last) openShown = true else add(record)
            if (openShown) add(last)
            val end = records.lastLine(last)
            listOf(CodeEditor.Replacement(Place.START, Place(end, records.line(end).length), out.toString()))
        }, only = of) {
            written()
            editor.undo.record(ViewEdit(before, viewState()))
        }
        // The file already as the view shows it: only the view is put back to show the file.
        if (!changed && unchanged) written()
        if (changed) select(Cell(0, caret.column))
        return changed
    }

    /** What the view asks of the rows, as it stands: kept with a write of the view, to undo. */
    private class ViewState(val sort: List<TableSort>, val filters: Map<Int, String>, val values: Map<Int, ValueFilter>, val onlyMatching: Boolean)

    private fun viewState() = ViewState(sort, filters.toMap(), valueFilters.toMap(), onlyMatching)

    /** The view's sort and filters put back with the text as a write of the view is undone, written again as it is redone. */
    private inner class ViewEdit(private val before: ViewState, private val after: ViewState) : toolkit.ui.model.Edit {
        override val name: String get() = ""
        override fun apply() = restore(after)
        override fun revert() = restore(before)

        private fun restore(state: ViewState) {
            sort = state.sort
            filters.clear()
            filters.putAll(state.filters)
            valueFilters.clear()
            valueFilters.putAll(state.values)
            onlyMatching = state.onlyMatching
        }
    }

    /**
     * Moves what is kept by column (filters, widths, the sort) for columns from [from] on by [by]: a column added
     * there (1) or the columns before it taken away (negative), what they held going with them.
     */
    private fun shiftColumns(from: Int, by: Int) {
        val before = columnState()
        val gone = if (by < 0) (from + by) until from else IntRange.EMPTY
        fun moved(column: Int): Int? = when {
            column in gone -> null
            column >= from -> column + by
            else -> column
        }
        val oldFilters = filters.toMap()
        filters.clear()
        for ((column, typed) in oldFilters) moved(column)?.let { filters[it] = typed }
        val oldValues = valueFilters.toMap()
        valueFilters.clear()
        for ((column, filter) in oldValues) moved(column)?.let { valueFilters[it] = filter }
        val oldWidths = widths.toMap()
        widths.clear()
        for ((column, width) in oldWidths) moved(column)?.let { widths[it] = width }
        sort = sort.mapNotNull { part -> moved(part.column)?.let { part.copy(column = it) } }
        // Records past the sample may be wider than it says: the table keeps their columns, less those taken away.
        val wanted = maxOf(1, columns + by)
        sample()
        if (columns < wanted) {
            columns = wanted
            fit()
        }
        editor.undo.record(ColumnsEdit(before, columnState()))
    }

    /** What the table keeps by column, as it stands. */
    private class ColumnState(
        val filters: Map<Int, String>, val values: Map<Int, ValueFilter>, val widths: Map<Int, Float>, val sort: List<TableSort>, val columns: Int,
    )

    private fun columnState() = ColumnState(filters.toMap(), valueFilters.toMap(), widths.toMap(), sort, columns)

    private fun restore(state: ColumnState) {
        filters.clear()
        filters.putAll(state.filters)
        valueFilters.clear()
        valueFilters.putAll(state.values)
        widths.clear()
        widths.putAll(state.widths)
        sort = state.sort
        columns = state.columns
        fit()
    }

    /** Filters, widths and the sort moved with the columns, put back with the text as the step is undone, again as it is redone. */
    private inner class ColumnsEdit(private val before: ColumnState, private val after: ColumnState) : toolkit.ui.model.Edit {
        override val name: String get() = ""
        override fun apply() = restore(after)
        override fun revert() = restore(before)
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

    /**
     * Replaces the find query's matches in the caret's cell and goes to the next cell that matches (IntelliJ's
     * Replace); where the caret's cell does not match, it goes to the next that does first, to replace at the next press.
     */
    fun replaceOne() {
        val found = rows ?: return
        if (editor.readOnly) return
        val record = recordOf(caret.row)
        if (!found.matches(record, caret.column)) {
            nextMatch(caret, forward = true)?.let { select(it) }
            return
        }
        val replace = replacer() ?: return
        val at = caret
        replace(valueAt(at))?.let { setValues(mapOf(at to it), "Replace".loc) }
        nextMatch(at, forward = true)?.takeIf { it != at }?.let { select(it) }
    }

    /** Replaces every match in the rows shown, as one undo step, worked out off the UI thread; how many cells changed. */
    suspend fun replaceAll(): Int {
        val found = rows ?: return 0
        if (editor.readOnly || found.matches.isEmpty()) return 0
        val query = find
        val replacement = replacement
        val format = format
        val header = headerRecords
        val filters = filters.toMap()
        val values = valueFilters.toMap()
        var count = 0
        rewrite("Replace all".loc, { records ->
            // The matches found again in the records as they are, among the rows the filters show.
            val matches = TableRows.compute(records, header, filters, query, onlyMatching = false, sort = emptyList(), values = values)?.matches ?: return@rewrite emptyList()
            val replace = replacer(query, replacement) ?: return@rewrite emptyList()
            val out = ArrayList<CodeEditor.Replacement>()
            var record = -1
            var spans: Array<FieldSpan> = emptyArray()
            var values: Array<String> = emptyArray()
            for (match in matches) {
                val r = (match ushr 32).toInt()
                val column = match.toInt()
                if (r >= records.size) continue
                if (r != record) {
                    record = r
                    val read = records.spans(r)
                    values = read.first
                    spans = read.second
                }
                val span = spans.getOrNull(column) ?: continue
                val put = replace(values.getOrElse(column) { "" }) ?: continue
                out += CodeEditor.Replacement(span.start, span.end, format.encode(put, span.quoted))
            }
            count = out.size
            out
        })
        return count
    }

    private fun replacer(query: FindQuery = find, replacement: String = this.replacement): ((String) -> String?)? = try {
        ditto.ide.code.CodeFind.replacer(query, replacement)
    } catch (failure: ditto.ide.code.FindSyntaxException) {
        null
    }

    /** How many cells match the find query, and which of them the caret is on (1 up), 0 where none. */
    fun matchPosition(): Pair<Int, Int> {
        val found = rows ?: return 0 to 0
        val record = recordOf(caret.row)
        val at = found.matches.search(TableRows.pack(record, caret.column))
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
        private val WIDE_SCRIPTS = setOf("HAN", "HIRAGANA", "KATAKANA", "HANGUL")

        const val SAMPLE = 200

        /** How many characters' room a column's name has beside it: the filter's funnel and the sort arrow. */
        const val NAME_ROOM = 7

        /** How many replacements one edit makes field by field; more go as one change over their lines. */
        const val MERGE_FROM = 256

        /** How many times a change to many records is worked out off the UI thread while the text is edited under it. */
        private const val OFF_THREAD_ATTEMPTS = 3

        /** How many records one core reads at a time for a change to many. */
        private const val CHUNK = 16_384

        /** The lines of [records] from [from] to [to], the first from its column, the last to its. */
        private fun linesBetween(records: RecordsSnapshot, from: Place, to: Place): Array<String?> {
            if (from.line == to.line) return arrayOf(records.line(from.line).substring(from.column, to.column))
            val out = arrayOfNulls<String>(to.line - from.line + 1)
            out[0] = records.line(from.line).substring(from.column)
            for (line in from.line + 1 until to.line) out[line - from.line] = records.line(line)
            out[out.size - 1] = records.line(to.line).substring(0, to.column)
            return out
        }

        /** [replacements] (none overlapping) as one, over the lines from the first's to the last's, read through [line]. */
        private fun merged(replacements: List<CodeEditor.Replacement>, line: (Int) -> String): CodeEditor.Replacement {
            // Most come in order already (one a record, record by record): sorted only where they do not.
            val sorted = if ((1 until replacements.size).all { replacements[it - 1].from <= replacements[it].from }) replacements else replacements.sortedBy { it.from }
            val first = Place(sorted.first().from.line, 0)
            val lastLine = sorted.maxOf { it.to.line }
            val last = Place(lastLine, line(lastLine).length)
            val out = StringBuilder()
            fun copy(from: Place, to: Place) {
                if (from.line == to.line) {
                    out.append(line(from.line), from.column, to.column)
                    return
                }
                val head = line(from.line)
                out.append(head, from.column, head.length)
                for (l in from.line + 1 until to.line) out.append('\n').append(line(l))
                out.append('\n').append(line(to.line), 0, to.column)
            }
            var at = first
            for (replacement in sorted) {
                copy(at, replacement.from)
                out.append(replacement.text)
                at = replacement.to
            }
            copy(at, last)
            return CodeEditor.Replacement(first, last, out.toString())
        }

        /** The most cells the selection's sums are worked out over as it changes. */
        const val STATS_LIMIT = 20_000L

        /** The fewest and most characters wide a column is made to fit its values. */
        const val MIN_CHARS = 3
        const val MAX_CHARS = 48

        /** How wide [value] shows, in digits: as the interface's letters are, narrow and wide, rounded up. */
        fun displayLength(value: String): Int {
            var tenths = 0
            for (c in value) tenths += when (c) {
                in "iljI|.,:;'!`" -> 5
                in "ftr()[]{} -/\\\"" -> 7
                in "mwMW@%" -> 17
                in 'A'..'Z' -> 13
                in '\u0000'..'\u10FF' -> 10
                else -> if (Unicode.script(c.code) in WIDE_SCRIPTS) 18 else 12
            }
            return (tenths + 9) / 10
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
