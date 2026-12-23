package ditto.ide.csv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ditto.ide.code.TableSort
import toolkit.text.loc
import toolkit.ui.Checkbox
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.MenuItem
import toolkit.ui.PopupMenu
import toolkit.ui.TextInput
import toolkit.ui.Theme
import toolkit.ui.popupShadow

/** A right-click's menu in the table: on [column]'s name where [cell] is null, else on that cell; at [at] in the window. */
internal class TableMenuAt(val column: Int, val cell: Cell?, val at: IntOffset)

/** [column]'s value list, opened from its funnel, at [at] in the window. */
internal class ValueListAt(val column: Int, val at: IntOffset)

/**
 * A column name's or a cell's right-click menu: sorting by the column, its value list, quick filters by the cell's
 * value, clearing filters, and applying the view's sort and filters to the file: in [work], the table's, which outlives
 * the menu.
 */
@Composable
internal fun TableMenu(state: TableState, menu: TableMenuAt, work: CoroutineScope, openValues: (Int) -> Unit, onDismiss: () -> Unit) {
    val column = menu.column
    val name = state.columnName(column)
    val items = buildList {
        val cell = menu.cell
        if (cell == null) {
            add(MenuItem.heading(name, null))
            val now = state.sort.singleOrNull()?.takeIf { it.column == column }
            add(MenuItem("Sort ascending".loc, checked = now?.descending == false) { state.sort = listOf(TableSort(column, descending = false)) })
            add(MenuItem("Sort descending".loc, checked = now?.descending == true) { state.sort = listOf(TableSort(column, descending = true)) })
            add(MenuItem("Show as written".loc, enabled = state.sort.isNotEmpty()) { state.sort = emptyList() })
            add(MenuItem.SEPARATOR)
            add(MenuItem("Filter by values…".loc) { openValues(column) })
        } else {
            add(MenuItem("Copy".loc, shortcut = "Ctrl+C") { state.editor.clipboard.text = state.copied() })
            add(MenuItem("Paste".loc, shortcut = "Ctrl+V", enabled = !state.editor.readOnly) { state.editor.clipboard.text?.let(state::paste) })
            add(MenuItem.SEPARATOR)
            val value = state.valueAt(cell)
            val shown = quoted(value)
            add(MenuItem("Show only {value} in {column}".loc("value" to shown, "column" to name)) { state.filterValues(column, ValueFilter.only(value)) })
            add(MenuItem("Hide {value} in {column}".loc("value" to shown, "column" to name)) {
                state.filterValues(column, (state.valueFilters[column] ?: ValueFilter.ALL).with(value, shown = false))
            })
        }
        add(MenuItem("Clear this column's filter".loc, enabled = state.filtered(column)) { state.clearFilter(column) })
        add(MenuItem("Clear every filter".loc, enabled = state.holdsBack) { state.clearFilters() })
        addAll(applyItems(state, work))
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

/**
 * [column]'s value list, as Excel's autofilter: each of its values in the rows the other columns' filters show, with
 * how many rows hold it and a box saying whether they show, a field searching the list, and Select all over what the
 * search finds. Each change filters the rows at once.
 */
@Composable
internal fun ValueList(state: TableState, list: ValueListAt, onDismiss: () -> Unit) {
    val column = list.column
    var values by remember(column) { mutableStateOf<ColumnValues?>(null) }
    LaunchedEffect(column, state.editor.revision, state.header) { values = state.columnValues(column) ?: values }
    var search by remember(column) { mutableStateOf("") }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    val colors = Theme.colors
    val filter = state.valueFilters[column] ?: ValueFilter.ALL
    val all = values
    // The values the search finds, by their place in the list: worked out again only as the search or the values change.
    val found = remember(all, search) {
        if (all == null) IntArray(0)
        else if (search.isEmpty()) IntArray(all.size) { it }
        else (0 until all.size).filter { all.values[it].contains(search, ignoreCase = true) }.toIntArray()
    }
    EditorPopup(
        onDismissRequest = onDismiss,
        at = list.at,
        focusable = true,
        onPreviewKeyEvent = { event -> (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) onDismiss() } },
    ) {
        Column(
            Modifier.width(300.dp).popupShadow(10.dp).background(colors.panelRaised).border(1.dp, colors.borderStrong).padding(8.dp),
        ) {
            TextInput(search, { search = it }, placeholder = "Search the values".loc, live = true, focusRequester = field, style = Theme.type.small)
            Spacer(Modifier.height(6.dp))
            if (all == null) {
                Label("Counting the values".loc, style = Theme.type.small, color = colors.textMuted)
                return@Column
            }
            val names = found.map { all.values[it] }
            val allShown = found.all { filter.matches(all.values[it]) }
            ValueRow(if (search.isEmpty()) "Select all".loc else "Select all found".loc, null, allShown, strong = true) {
                state.filterValues(column, filter.withAll(names, shown = !allShown))
            }
            val listState = rememberLazyListState()
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), state = listState) {
                items(found.size) { i ->
                    val value = all.values[found[i]]
                    ValueRow(if (value.isEmpty()) "(empty)".loc else value.replace('\n', '⏎'), all.counts[found[i]], filter.matches(value), strong = false) {
                        state.filterValues(column, filter.with(value, shown = !filter.matches(value)))
                    }
                }
            }
            if (found.isEmpty()) Label("No value holds that".loc, style = Theme.type.small, color = colors.textMuted)
        }
    }
}

/** One line of a value list: its box, the value, how many rows hold it; a click anywhere on it turns the box. */
@Composable
private fun ValueRow(text: String, count: Int?, checked: Boolean, strong: Boolean, toggle: () -> Unit) {
    val colors = Theme.colors
    Row(Modifier.fillMaxWidth().clickable { toggle() }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, { toggle() })
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) { Label(text, style = Theme.type.small, color = if (strong) colors.text else colors.textSecondary) }
        if (count != null) {
            Spacer(Modifier.width(8.dp))
            Label(count.toString(), style = Theme.type.small, color = colors.textMuted)
        }
    }
}
