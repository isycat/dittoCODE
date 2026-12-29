package ditto.ide.csv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import com.isycat.compose.ditto.DittoIcons
import ditto.ide.code.TableSort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import toolkit.appshell.keys.KeyChord
import toolkit.text.loc
import toolkit.ui.Icons
import toolkit.ui.MenuItem
import toolkit.ui.PopupMenu

/** A right-click's menu in the table: on [column]'s name where [cell] is null, else on that cell; at [at] in the window. */
internal class TableMenuAt(val column: Int, val cell: Cell?, val at: IntOffset)

/**
 * A column name's or a cell's right-click menu: sorting by the column and its value list; over a cell also copying,
 * pasting and quick filters by its value; over the name also clearing filters, and applying the view's sort and filters
 * to the file: in [work], the table's, which outlives the menu.
 */
@Composable
internal fun TableMenu(state: TableState, menu: TableMenuAt, work: CoroutineScope, openValues: (Int) -> Unit, onDismiss: () -> Unit) {
    val column = menu.column
    val name = state.columnName(column)
    val items = buildList {
        val cell = menu.cell
        if (cell != null) {
            add(MenuItem("Copy".loc, shortcut = keys("Ctrl+C"), icon = DittoIcons.ContentCopy) { state.editor.clipboard.text = state.copied() })
            add(MenuItem("Paste".loc, shortcut = keys("Ctrl+V"), icon = DittoIcons.ContentPaste, enabled = !state.editor.readOnly) {
                val clipboard = state.editor.clipboard
                clipboard.read { clipboard.text?.let(state::paste) }
            })
            add(MenuItem.SEPARATOR)
            val value = state.valueAt(cell)
            val shown = quoted(value)
            add(MenuItem("Show only {value} in {column}".loc("value" to shown, "column" to name), icon = Icons.Filter) { state.filterValues(column, ValueFilter.only(value)) })
            add(MenuItem("Hide {value} in {column}".loc("value" to shown, "column" to name), icon = DittoIcons.VisibilityOff) {
                state.filterValues(column, (state.valueFilters[column] ?: ValueFilter.ALL).with(value, shown = false))
            })
            add(MenuItem.SEPARATOR)
        }
        val now = state.sort.singleOrNull()?.takeIf { it.column == column }
        add(MenuItem("Sort ascending".loc, icon = DittoIcons.ArrowUpward, checked = now?.descending == false) { state.sort = listOf(TableSort(column, descending = false)) })
        add(MenuItem("Sort descending".loc, icon = DittoIcons.ArrowDownward, checked = now?.descending == true) { state.sort = listOf(TableSort(column, descending = true)) })
        add(MenuItem("Show as written".loc, icon = Icons.File, enabled = state.sort.isNotEmpty()) { state.sort = emptyList() })
        if (cell == null) add(MenuItem.SEPARATOR)
        add(MenuItem("Filter by values…".loc, icon = Icons.Filter) { openValues(column) })
        if (cell == null) {
            if (state.filtered(column)) add(MenuItem("Clear this column's filter".loc, icon = DittoIcons.Close) { state.clearFilter(column) })
            if (state.holdsBack) add(MenuItem("Clear every filter".loc, icon = DittoIcons.Close) { state.clearFilters() })
            addAll(applyItems(state, work))
        }
    }
    PopupMenu(items, onDismiss = onDismiss, at = menu.at)
}

/** The menu's entries applying the view to the file, as the table's Apply button gives them, a separator first: those there is something to apply for. */
private fun applyItems(state: TableState, work: CoroutineScope): List<MenuItem> {
    val sorted = state.sort.isNotEmpty()
    val filtered = state.holdsBack
    if (!sorted && !filtered) return emptyList()
    val writable = !state.editor.readOnly && state.busy == null
    fun apply(label: String, tip: String, order: Boolean, keep: Boolean) =
        MenuItem(label, icon = Icons.Save, enabled = writable, tip = tip) { work.launch { state.writeView(order, keep) } }
    return listOfNotNull(
        MenuItem.SEPARATOR,
        if (sorted) apply("Apply the sort to the file".loc, "Writes every row in this order, those filtered out too".loc, order = true, keep = false) else null,
        if (filtered) apply("Apply the filters to the file".loc, "Deletes the rows filtered out".loc, order = false, keep = true) else null,
        if (sorted && filtered) apply("Apply both".loc, "Writes the file as the table shows it".loc, order = true, keep = true) else null,
    )
}

/** [value] as a menu names it: quoted, shortened, its line breaks shown as ⏎; "(empty)" where it is empty. */
private fun quoted(value: String): String {
    if (value.isEmpty()) return "(empty)".loc
    val line = value.replace('\n', '⏎')
    return "“" + (if (line.length > 32) line.take(31) + "…" else line) + "”"
}

/** [chord] as this system writes it in a menu. */
internal fun keys(chord: String): String = KeyChord.parse(chord)!!.text()
