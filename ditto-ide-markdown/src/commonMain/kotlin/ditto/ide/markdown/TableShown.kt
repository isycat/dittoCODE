package ditto.ide.markdown

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ditto.commonmark.ext.gfm.tables.TableBlock
import ditto.commonmark.ext.gfm.tables.TableBody
import ditto.commonmark.ext.gfm.tables.TableCell
import ditto.commonmark.ext.gfm.tables.TableHead
import ditto.commonmark.ext.gfm.tables.TableRow
import ditto.commonmark.node.Code
import ditto.commonmark.node.HardLineBreak
import ditto.commonmark.node.Node
import ditto.commonmark.node.SoftLineBreak
import ditto.commonmark.node.Text
import ditto.ide.code.SortKey
import ditto.ide.code.TableSort
import ditto.ide.code.TextChange
import ditto.ide.code.clicked
import ditto.ide.code.compare

/**
 * How the live view shows one Markdown table: its rows sorted by the columns whose arrows were clicked, a long one a
 * page at a time. The view's alone: the text, and its undo steps, know nothing of it. Made for a table once it is
 * sorted, or long enough for pages: any other costs nothing more.
 */
@Stable
internal class TableShown(private val tables: TablesShown) {
    /** The columns the rows sort by, the first deciding first; empty where they show as written. */
    var sort: List<TableSort> by mutableStateOf(emptyList())
        private set

    private var turned by mutableIntStateOf(0)

    /** Whether every row of a long table shows, not a page of them. */
    var whole by mutableStateOf(false)
        private set

    /** Where the table begins in the text, as the text now is; kept by [tables] once the view differs from the text. */
    var start = 0

    private var table: TableBlock? = null
    private var entry: TopEntry? = null
    private var body: List<TableRow> = emptyList()

    // The body's rows in the order they show, as they sorted when last asked: a cell typed in keeps its row's place.
    private var order: IntArray? = null

    /** The table as the text now has it: [table], in [entry]. */
    fun read(table: TableBlock, entry: TopEntry) {
        this.table = table
        this.entry = entry
        body = (table.firstChild?.next as? TableBody)?.rows().orEmpty()
        if (sort.isNotEmpty() && order?.size != body.size) order = sorted()
    }

    /** How many rows it has under its header. */
    val count: Int get() = body.size

    /** Whether it is long enough to show in pages. */
    val long: Boolean get() = body.size > LONG

    /** How many pages it shows in; 1 where every row shows. */
    val pages: Int get() = if (whole || !long) 1 else (body.size + PAGE - 1) / PAGE

    /** The page shown, from 0. */
    val page: Int get() = turned.coerceIn(0, pages - 1)

    /** The rows shown, by their places in the order shown. */
    val places: IntRange get() = if (pages == 1) body.indices else page * PAGE until minOf(body.size, (page + 1) * PAGE)

    /** Whether the rows show in another way than the text has them. */
    val differs: Boolean get() = sort.isNotEmpty() || pages > 1

    /** The body's rows shown, in order. */
    fun rows(): List<TableRow> = if (sort.isEmpty() && pages == 1) body else places.map { body[rowAt(it)] }

    /** Sorts by [column], as a click on its arrow does ([clicked]), from the first page. */
    fun sortBy(column: Int, adding: Boolean) {
        sort = sort.clicked(column, adding)
        order = if (sort.isEmpty()) null else sorted()
        turned = 0
        tables.keep(this)
    }

    /** Shows [page]. */
    fun turn(page: Int) {
        turned = page.coerceIn(0, pages - 1)
        tables.keep(this)
    }

    /** Shows every row, or pages again. */
    fun showWhole(whole: Boolean) {
        this.whole = whole
        turned = 0
        tables.keep(this)
    }

    private fun sorted(): IntArray {
        val sort = sort
        val keys = sort.map { SortKey(body.size, it.descending) }
        for ((index, row) in body.withIndex()) {
            val cells = row.cells()
            for ((k, key) in keys.withIndex()) cells.getOrNull(sort[k].column)?.let { key.put(index, textOf(it)) }
        }
        return Array(body.size) { it }.apply { sortWith(keys::compare) }.toIntArray()
    }

    private fun rowAt(place: Int): Int = order?.get(place) ?: place
    private fun placeOf(row: Int): Int = order?.indexOf(row) ?: row

    // Moves over the rows as shown. Offsets are the text's.

    private val shift: Int get() = entry?.shift ?: 0
    private fun startOf(cell: Node?): Int? = cell?.let { ditto.ide.markdown.startOf(it) }?.plus(shift)
    private fun endOf(cell: Node?): Int? = cell?.let { ditto.ide.markdown.endOf(it) }?.plus(shift)

    /** Where [cell]'s text begins, and ends: past the space after its opening pipe where it is empty. */
    private fun textStart(cell: Node?): Int? = startOf(cell?.firstChild) ?: startOf(cell)?.let { minOf(it + 1, endOf(cell) ?: it) }
    private fun textEnd(cell: Node?): Int? = endOf(cell?.lastChild) ?: textStart(cell)

    /** Where the table begins and ends. */
    val from: Int get() = startOf(table) ?: 0
    val to: Int get() = endOf(table) ?: 0

    fun has(cell: Node): Boolean = cell is TableCell && cell.parent?.parent?.parent === table

    /** The body's row at [offset], and the cell there; null where it is in none. */
    private fun rowOf(offset: Int): Pair<Int, Int>? {
        if (offset !in from..to) return null
        val row = body.indexOfFirst { offset in (startOf(it) ?: return@indexOfFirst false)..(endOf(it) ?: -1) }
        if (row < 0) return null
        return row to body[row].cells().indexOfLast { (startOf(it) ?: Int.MAX_VALUE) <= offset }.coerceAtLeast(0)
    }

    /** Whether [offset] lies in a row that another page shows. */
    fun hides(offset: Int): Boolean = pages > 1 && rowOf(offset)?.let { (row, _) -> placeOf(row) !in places } == true

    /** Turns to the page that shows the row at [offset]. */
    fun turnTo(offset: Int) {
        val (row, _) = rowOf(offset) ?: return
        turn(placeOf(row) / PAGE)
    }

    /** The cells of the row [by] rows from [cell]'s as shown, the header above the first; null past either end. */
    private fun cellsBeside(cell: Node, by: Int): List<Node>? {
        val row = cell.parent ?: return null
        val at = body.indexOfFirst { it === row }.let { if (it < 0) -1 else placeOf(it) } + by
        return when {
            at < -1 || at >= body.size -> null
            at == -1 -> (table?.firstChild?.firstChild as? TableRow)?.cells()
            else -> body[rowAt(at)].cells()
        }
    }

    /** Where the cell above or below [cell] on another page begins; null where its page shows it, or there is none. */
    fun overThePage(cell: Node, down: Boolean): Int? {
        if (pages == 1) return null
        val row = body.indexOfFirst { it === cell.parent }
        if (row < 0 || placeOf(row) + (if (down) 1 else -1) in places) return null
        val column = (cell.parent as TableRow).cells().indexOf(cell)
        return textStart(cellsBeside(cell, if (down) 1 else -1)?.getOrNull(column))
    }

    /** Where the caret goes from the end of [cell] ([right]) or its start: into the next cell as shown; null past the table. */
    fun beside(cell: Node, right: Boolean): Int? {
        val cells = (cell.parent as TableRow).cells()
        val next = cells.getOrNull(cells.indexOf(cell) + if (right) 1 else -1)
            ?: cellsBeside(cell, if (right) 1 else -1)?.let { if (right) it.firstOrNull() else it.lastOrNull() }
        return if (right) textStart(next) else textEnd(next)
    }

    /** Where the cell [by] rows from that at [offset] begins, as shown ([by] 0: that cell itself). */
    fun rowsFrom(offset: Int, by: Int): Int? {
        val (row, column) = rowOf(offset) ?: return null
        val cell = body[row].cells().getOrNull(column) ?: return null
        return textStart((if (by == 0) body[row].cells() else cellsBeside(cell, by))?.getOrNull(column))
    }

    /** Where the cell at [offset] ends. */
    fun endAt(offset: Int): Int? = rowOf(offset)?.let { (row, column) -> textEnd(body[row].cells().getOrNull(column)) }

    /** The body row [by] after body row [row] as shown; -1 for the header, [count] past the last. */
    fun rowBeside(row: Int, by: Int): Int {
        val at = (if (row < 0) -1 else placeOf(row)) + by
        return if (at < 0) -1 else if (at >= body.size) body.size else rowAt(at)
    }

    companion object {
        /** A table of more rows than this shows a page at a time. */
        const val LONG = 50

        /** How many rows a page shows. */
        const val PAGE = 25

        private fun TableBody.rows(): List<TableRow> = generateSequence(firstChild) { it.next }.filterIsInstance<TableRow>().toList()
        private fun TableRow.cells(): List<Node> = generateSequence(firstChild) { it.next }.filterIsInstance<TableCell>().toList()

        /** [node]'s text as it reads, its markup left out. */
        private fun textOf(node: Node): String = StringBuilder().also { out ->
            fun visit(node: Node) {
                when (node) {
                    is Text -> out.append(node.literal)
                    is Code -> out.append(node.literal)
                    is Emoji -> out.append(node.characters)
                    is SoftLineBreak, is HardLineBreak -> out.append(' ')
                    else -> generateSequence(node.firstChild) { it.next }.forEach(::visit)
                }
            }
            visit(node)
        }.toString().trim()
    }
}

/** The tables a live view shows ([TableShown]): those on the screen, and how those sorted or paged by hand were left. */
internal class TablesShown {
    private val kept = ArrayList<TableShown>()
    private val drawn = ArrayList<TableShown>()

    /** Grows as a table is first sorted or paged, so its view asks for how it shows. */
    var version by mutableIntStateOf(0)
        private set

    /** The header cell the pointer is on, whose arrow shows; and whether it is on the arrow, which a click sorts by. */
    var hovered: Node? by mutableStateOf(null)
    var onArrow = false

    /** How [table], in [entry], shows; null for one to show as written. */
    fun of(table: TableBlock, entry: TopEntry): TableShown? {
        if (kept.isEmpty() && !holds(table, TableShown.LONG + 1)) return null
        val start = (startOf(table) ?: 0) + entry.shift
        val shown = kept.firstOrNull { it.start == start } ?: if (holds(table, TableShown.LONG + 1)) TableShown(this) else return null
        shown.read(table, entry)
        return shown
    }

    /** Sorts the table of the header cell [head], in [entry], by its column, as a click on its arrow does. */
    fun sortBy(head: Node, entry: TopEntry, adding: Boolean) {
        val table = head.parent?.parent?.parent as? TableBlock ?: return
        val shown = drawn.firstOrNull { it.has(head) } ?: TableShown(this).also { it.read(table, entry) }
        shown.sortBy(generateSequence(head.previous) { it.previous }.count(), adding)
    }

    fun keep(shown: TableShown) {
        if (shown in kept) return
        shown.start = shown.from
        kept += shown
        version++
    }

    fun drawn(shown: TableShown) {
        drawn += shown
    }

    fun gone(shown: TableShown) {
        drawn -= shown
    }

    /** The table with [cell], where its rows show in another way than the text has them. */
    fun holding(cell: Node): TableShown? = drawn.firstOrNull { it.differs && it.has(cell) }

    /** The table with a row at [offset] that another page shows. */
    fun hiding(offset: Int): TableShown? = drawn.firstOrNull { it.hides(offset) }

    /** The table at [offset], where its rows show in another way than the text has them. */
    fun at(offset: Int): TableShown? = drawn.firstOrNull { it.differs && offset in it.from..it.to }

    companion object {
        /** Whether [cell] is a header's, of a table with rows to sort. */
        fun sorts(cell: Node): Boolean = cell is TableCell && cell.parent?.parent.let { it is TableHead && holds(it.parent as TableBlock, 2) }

        /** Whether [table] has [count] rows under its header, or more. */
        private fun holds(table: TableBlock, count: Int): Boolean {
            var row = table.firstChild?.next?.firstChild
            var left = count
            while (row != null && --left > 0) row = row.next
            return row != null
        }
    }

    /** Follows a [change] of the text at [at]: a table keeps how it shows while its first line stands, wherever it moves. */
    fun changed(change: TextChange, at: Int) {
        if (kept.isEmpty()) return
        val end = at + change.removedLength
        val delta = change.insertedLength - change.removedLength
        val each = kept.iterator()
        while (each.hasNext()) {
            val shown = each.next()
            val start = shown.start
            when {
                start < at -> {}
                start >= end && (start > at || change.inserted.endsWith('\n')) -> shown.start = start + delta
                // Its cells laid out again, or its first typed in: what stood before it stands, and it is a table still.
                change.inserted.startsWith(change.removed.take(start - at)) && ('\n' !in change.removed || '|' in change.inserted) -> {}
                else -> each.remove()
            }
        }
    }
}
