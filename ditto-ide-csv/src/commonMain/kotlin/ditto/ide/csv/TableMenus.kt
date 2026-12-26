package ditto.ide.csv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import com.isycat.compose.ditto.DittoIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ditto.ide.code.TableSort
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
            add(MenuItem("Copy".loc, shortcut = "Ctrl+C", icon = DittoIcons.ContentCopy) { state.editor.clipboard.text = state.copied() })
            add(MenuItem("Paste".loc, shortcut = "Ctrl+V", icon = DittoIcons.ContentPaste, enabled = !state.editor.readOnly) {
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
        add(MenuItem("Show as written".loc, enabled = state.sort.isNotEmpty()) { state.sort = emptyList() })
        if (cell == null) add(MenuItem.SEPARATOR)
        add(MenuItem("Filter by values…".loc, icon = Icons.Filter) { openValues(column) })
        if (cell == null) {
            add(MenuItem("Clear this column's filter".loc, enabled = state.filtered(column)) { state.clearFilter(column) })
            add(MenuItem("Clear every filter".loc, enabled = state.holdsBack) { state.clearFilters() })
            addAll(applyItems(state, work))
        }
    }
    PopupMenu(items, onDismiss = onDismiss, at = menu.at)
}

/** The menu's entries applying the view to the file, as the table's Apply button gives them: a separator first. */
internal fun applyItems(state: TableState, work: CoroutineScope): List<MenuItem> {
    val writable = !state.editor.readOnly && state.busy == null
    val sorted = state.sort.isNotEmpty()
    val filtered = state.holdsBack
    return listOf(
        MenuItem.SEPARATOR,
        MenuItem("Apply the sort to the file".loc, enabled = writable && sorted, tip = "Writes every row in this order, those filtered out too".loc) {
            work.launch { state.writeView(order = true, keep = false) }
        },
        MenuItem("Apply the filters to the file".loc, enabled = writable && filtered, tip = "Deletes the rows filtered out".loc) {
            work.launch { state.writeView(order = false, keep = true) }
        },
        MenuItem("Apply both".loc, enabled = writable && sorted && filtered, tip = "Writes the file as the table shows it".loc) {
            work.launch { state.writeView(order = true, keep = true) }
        },
    )
}

/** [value] as a menu names it: quoted, shortened, its line breaks shown as ⏎; "(empty)" where it is empty. */
private fun quoted(value: String): String {
    if (value.isEmpty()) return "(empty)".loc
    val line = value.replace('\n', '⏎')
    return "“" + (if (line.length > 32) line.take(31) + "…" else line) + "”"
}
