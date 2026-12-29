package ditto.ide.csv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Along
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.FloatingContent
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.Menu
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.Side
import com.isycat.compose.ditto.Text
import com.isycat.compose.ditto.floating
import ditto.ide.DittoParts
import ditto.ide.DocumentBar
import ditto.ide.FootBar
import ditto.ide.StatusText
import ditto.ide.PartIcons
import ditto.ide.PartsBox
import ditto.ide.takesPointer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.Label
import toolkit.ui.Theme
import toolkit.ui.Tip

/** How much the table scrolls on past its last row, for the tools over its foot to leave every row clear. */
internal val TABLE_FOOT = 112.dp

/**
 * What floats over the table's foot: how its rows are sorted and filtered, each with a cross that ends it, where the caret
 * is and what is selected; and under them its tools.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.TableTools(state: TableState, work: CoroutineScope, backToTable: () -> Unit) = PartsBox(Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            state.sort.firstOrNull()?.let { first ->
                TableChip(
                    state.sortSaid(),
                    if (first.descending) DittoIcons.ArrowDownward else DittoIcons.ArrowUpward,
                ) { state.sort = emptyList() }
            }
            for (column in (state.filters.keys + state.valueFilters.keys).filter(state::filtered).sorted()) {
                TableChip("${state.columnName(column)} ${state.filterSaid(column)}", PartIcons.Filter) { state.clearFilter(column) }
            }
            Selected(state)
        }
        FootBar {
            DocumentBar {
                val writable = !state.editor.readOnly
                // A greyed button says why in place of what it does.
                val locked = "The file is read-only".loc
                Tool(DittoIcons.Add, if (writable) "Add a row below".loc else locked, listOf("Alt", "Insert"), enabled = writable) { state.addRow(); backToTable() }
                Tool(DittoIcons.Delete, if (writable) "Delete the selected rows".loc else locked, listOf("Ctrl", "Delete"), enabled = writable) { state.deleteRows(); backToTable() }
                Box {
                    var open by remember { mutableStateOf(false) }
                    IconButton(PartIcons.Columns, "Add or delete columns".loc, { open = !open }, size = IconSize.Tool, opensMenu = true, tipSide = Side.Above)
                    if (open) Menu({ open = false }, Side.Above, Along.Middle, 10.dp) {
                        listOf(
                            MenuItem("Add a column to the right".loc, keys = "Alt+Shift+Insert", enabled = writable) { work.launch { state.addColumn() }; backToTable() },
                            MenuItem("Delete the selected columns".loc, keys = "Ctrl+Shift+Delete", enabled = writable, deletes = true) { work.launch { state.deleteColumns() }; backToTable() },
                        )
                    }
                }
                Rule()
                Tool(DittoIcons.Search, "Find and replace in the cells".loc, listOf("Ctrl", "F"), on = state.findShown) { state.showFind(!state.findShown); if (!state.findShown) backToTable() }
                Tool(PartIcons.Filter, "Filter the rows by their columns' values".loc, on = state.filtering) { state.filtering = !state.filtering; if (!state.filtering) backToTable() }
                Tool(PartIcons.Save, applyName(state), enabled = state.appliable) { state.askApply() }
                Rule()
                Tool(PartIcons.HeaderRow, "First row names the columns".loc, on = state.header) { state.header = !state.header }
            }
        }
    }
}

/** What the Apply button is called: what it does, or why it can't just now. */
private fun applyName(state: TableState): String = when {
    state.appliable -> "Apply the sort and filters to the file".loc
    state.editor.readOnly -> "The file is read-only".loc
    state.busy != null || state.working -> "Wait until the table is done".loc
    else -> "Sort or filter the rows first, then apply that to the file".loc
}

@Composable
private fun Tool(icon: ImageVector, name: String, keys: List<String> = emptyList(), on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(icon, name, onClick, size = IconSize.Tool, keys = keys, on = on, enabled = enabled, tipSide = Side.Above)

@Composable
private fun Rule() = Spacer(Modifier.padding(horizontal = 4.dp).size(1.dp, 20.dp).background(Ditto.colors.outlineVariant))

/** One thing the table's rows are sorted or filtered by, and the cross that ends it. */
@Composable
private fun TableChip(text: String, icon: ImageVector, onEnd: () -> Unit) = Chip(end = 3.dp) {
    Icon(icon, null, size = 14.dp, tint = Ditto.colors.primary)
    Text(text, Modifier.widthIn(max = 280.dp), Ditto.type.small)
    IconButton(DittoIcons.Close, "Clear {what}".loc("what" to text), onEnd, size = IconSize.Small, tipSide = Side.Above)
}

@Composable
private fun Chip(end: androidx.compose.ui.unit.Dp = 10.dp, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.takesPointer().floating(Floating.Bar, RoundedCornerShape(9.dp)).height(32.dp).padding(start = 10.dp, end = end),
    Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
) { FloatingContent { content() } }

/** Where the caret is, and the selection's count, sum and average. */
@Composable
private fun Selected(state: TableState) = Chip {
    val caret = state.caret
    val row = if (state.rowCount == 0) 0 else state.recordOf(caret.row) + 1 - state.headerRecords
    Text("Row {row}, {column}".loc("row" to row, "column" to state.columnName(caret.column)), Modifier.widthIn(max = 280.dp), Ditto.type.caption, Ditto.colors.onSurfaceVariant)
    val (from, to) = state.selected
    if (from != to) {
        // Worked out again only as the selection or the text changes, not as the table draws.
        val (filled, numbers, sum) = remember(from, to, state.editor.revision, state.structure) { state.selectionSums() }
        val text = when {
            filled < 0 -> "{count} cells".loc("count" to ((to.row - from.row + 1).toLong() * (to.column - from.column + 1)))
            numbers > 0 -> "Count {count}, sum {sum}, average {average}".loc("count" to filled, "sum" to number(sum), "average" to number(sum / numbers))
            else -> "Count {count}".loc("count" to filled)
        }
        Text(text, Modifier.padding(start = 6.dp), Ditto.type.caption, Ditto.colors.onSurfaceVariant)
    }
}

/** The columns the rows are sorted by, in words. */
internal fun TableState.sortSaid(): String {
    val names = sort.map { columnName(it.column) }
    return names.drop(1).fold(names.first()) { said, name -> "{columns}, then {column}".loc("columns" to said, "column" to name) }
}

/** The table's part of the status pill: how many rows show, and what is being worked out. */
@Composable
internal fun TableStatus(state: TableState) {
    val shown = state.rowCount
    val all = maxOf(0, state.index.size - state.headerRecords)
    StatusText(if (shown == all) "{count} row".loc(all, "{count} rows") else "{shown} of {count} rows".loc("shown" to shown, "count" to all))
    val busy = state.busy
    if (busy != null || state.working) StatusText(busy ?: "Working out the rows".loc)
}

/** How the values are separated, chosen in the status pill whether the table or its source shows. */
@Composable
internal fun Separators(state: TableState) {
    var open by remember { mutableStateOf(false) }
    val names = DelimitedFormat.CHOICES
    Box {
        Tip("How the values are separated".loc) {
            StatusText(
                names.firstOrNull { it.first == state.format }?.second ?: state.format.name,
                Modifier.clickable { open = true }.pointerHoverIcon(PointerIcon.Hand),
            )
        }
        if (open) DittoParts {
            Menu({ open = false }, Side.Above, Along.End) { names.map { (format, name) -> MenuItem(name, checked = state.format == format) { state.chooseFormat(format) } } }
        }
    }
}

/** [value] as a sum shows: whole where it is, else to at most 6 places. */
private fun number(value: Double): String =
    if (value == kotlin.math.floor(value) && kotlin.math.abs(value) < 1e15) value.toLong().toString()
    else ditto.ide.schema.Decimal.ofDouble(value).rounded(12).stripped().toPlainString()
