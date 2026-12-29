package ditto.ide.csv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.Checkbox
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Field
import com.isycat.compose.ditto.Panel
import com.isycat.compose.ditto.Popover
import com.isycat.compose.ditto.ScrollHints
import com.isycat.compose.ditto.SearchField
import com.isycat.compose.ditto.Text
import com.isycat.compose.ditto.middleScroll
import com.isycat.compose.ditto.pressable
import ditto.ide.ClosePanel
import ditto.ide.DittoParts
import ditto.ide.PartIcons
import ditto.ide.PartsBox
import ditto.ide.takesPointer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.clearOfNotice

/**
 * The columns' filters, floating at the table's right: a field for each column, the one with the keyboard having its value
 * list under it, and at the foot, clearing them all and applying them to the file ([work] outlives the panel). Each
 * change filters the rows at once, and closing the panel leaves them filtered. Escape takes back what was typed, then closes.
 */
@Composable
internal fun BoxScope.TableFilterPanel(state: TableState, work: CoroutineScope, backToTable: () -> Unit) {
    if (!state.filtering) return
    val first = remember { state.caret.column.coerceIn(0, state.columns - 1) }
    var open by remember { mutableStateOf(first) }
    // What the open column's field held when it was entered, or kept since: what Escape puts back.
    var before by remember { mutableStateOf(state.filters[first].orEmpty()) }
    // The value list's search of the open column: with something typed in it, Escape empties it first.
    val search = remember(open) { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    fun close() {
        state.filtering = false
        backToTable()
    }
    PartsBox(actionPanel()) {
        Panel(
            "Filter".loc,
            Modifier.clearOfNotice().takesPointer().onPreviewKeyEvent { event ->
                val closes = event.type == KeyEventType.KeyDown && event.key == Key.Escape && state.filters[open].orEmpty() == before &&
                    !(searching && search.value.isNotEmpty())
                if (closes) close()
                closes
            },
            PartIcons.Filter, actions = { ClosePanel(::close) }, scrolls = false,
        ) {
            val list = rememberLazyListState(first)
            val focus = remember { FocusRequester() }
            var entered by remember { mutableStateOf(false) }
            // A table may have thousands of columns: only those in sight are made.
            ScrollHints(list, Modifier.fillMaxWidth().weight(1f, fill = false)) {
                LazyColumn(Modifier.fillMaxWidth().middleScroll(list).padding(horizontal = Ditto.sizes.padding), list, verticalArrangement = Arrangement.spacedBy(Ditto.sizes.gap)) {
                    items(state.columns) { column ->
                        // The caret's column has the keyboard as the panel opens, once it is there to have it.
                        if (column == first && !entered) LaunchedEffect(Unit) {
                            focus.requestFocus()
                            entered = true
                        }
                        ColumnFilter(
                            state, column, column == open, if (column == first) Modifier.focusRequester(focus) else Modifier,
                            before = { before }, onKeep = { before = it },
                            onOpen = {
                                if (column != open) {
                                    open = column
                                    before = state.filters[column].orEmpty()
                                }
                            },
                            search = search, onSearching = { searching = it }, backToTable = backToTable,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = Ditto.sizes.padding, top = 14.dp, end = Ditto.sizes.padding, bottom = Ditto.sizes.padding), verticalAlignment = Alignment.CenterVertically) {
                Button("Clear every filter".loc, { state.clearFilters(); before = "" }, icon = DittoIcons.Close, enabled = state.holdsBack)
                Spacer(Modifier.weight(1f))
                Button(
                    "Apply to the file".loc, { state.askApply() }, icon = PartIcons.Save,
                    enabled = state.appliable, tip = "Writes the file as the table shows it".loc,
                )
            }
        }
    }
}

/** [column]'s name and the field filtering by it, and while [open] its value list under them. */
@Composable
private fun ColumnFilter(
    state: TableState, column: Int, open: Boolean, field: Modifier, before: () -> String, onKeep: (String) -> Unit, onOpen: () -> Unit,
    search: MutableState<String>, onSearching: (Boolean) -> Unit, backToTable: () -> Unit,
) {
    val typed = state.filters[column].orEmpty()
    val name = state.columnName(column)
    fun set(text: String) {
        if (text.isEmpty()) state.filters.remove(column) else state.filters[column] = text
    }
    Column(verticalArrangement = Arrangement.spacedBy(Ditto.sizes.gap)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.width(72.dp).padding(end = 8.dp), color = Ditto.colors.onSurfaceVariant)
            val error = remember(typed) { CellFilter.read(typed).error }
            SaysWhatFilters(shows = error == null, Modifier.weight(1f)) {
                Field(
                    typed, { set(it); onKeep(it) }, name, field.fillMaxWidth().onFocusChanged { if (it.hasFocus) onOpen() }, "Any".loc,
                    error = error, onDraft = { set(it ?: before()) }, onEnter = { if (error == null) backToTable(); true },
                )
            }
        }
        if (open) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Ditto.raised).padding(8.dp),
            Arrangement.spacedBy(Ditto.sizes.gap),
        ) { ColumnValueList(state, column, search, onSearching = onSearching) }
    }
}

/** What a filter field takes, one line for each kind of condition ([CellFilter]). */
private val CONDITIONS get() = listOf(
    "text" to "contains the text".loc, "!text" to "does not".loc, "^text" to "begins with".loc, "text$" to "ends with".loc, "*, ?" to "wildcards".loc,
    "= != > < >= <=" to "compares".loc, "=" to "empty".loc, "a..b" to "between".loc, "/regex/" to "a regular expression".loc, "& |" to "and, or".loc,
)

/** [content], a filter's field, with what can be typed in it under it while the pointer rests there and it [shows]. */
@Composable
private fun SaysWhatFilters(shows: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    var resting by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf(false) }
    LaunchedEffect(resting) {
        said = false
        if (resting) {
            delay(REST_MS)
            said = true
        }
    }
    Box(
        modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) when (awaitPointerEvent(PointerEventPass.Initial).type) {
                    PointerEventType.Enter -> resting = true
                    PointerEventType.Exit, PointerEventType.Press -> resting = false
                    else -> {}
                }
            }
        }.onPreviewKeyEvent {
            resting = false
            false
        },
    ) {
        content()
        if (said && shows) EditorPopup(below = true) {
            DittoParts {
                Popover {
                    for ((typed, means) in CONDITIONS) Row {
                        Text(typed, Modifier.width(120.dp), Ditto.type.code, Ditto.colors.primary)
                        Text(means)
                    }
                }
            }
        }
    }
}

private const val REST_MS = 700L

/** [column]'s value list, opened from its funnel, at [at] in the window. */
internal class ValueListAt(val column: Int, val at: IntOffset)

/** [list]'s column's values ([ColumnValueList]) in a popup of their own; Escape or a click outside closes it. */
@Composable
internal fun ValueList(state: TableState, list: ValueListAt, onDismiss: () -> Unit) {
    val search = remember(list.column) { mutableStateOf("") }
    EditorPopup(
        onDismissRequest = onDismiss, at = list.at, focusable = true,
        // With something searched for, Escape is the search field's, which empties.
        onPreviewKeyEvent = { event -> (event.type == KeyEventType.KeyDown && event.key == Key.Escape && search.value.isEmpty()).also { if (it) onDismiss() } },
    ) {
        DittoParts { Popover(Modifier.width(300.dp)) { ColumnValueList(state, list.column, search, focused = true) } }
    }
}

/**
 * [column]'s values, as Excel's autofilter: each of its values in the rows the other columns' filters show, with how many
 * rows hold it and a box saying whether they show, a field searching the list, and Select all over what the search finds.
 * Each change filters the rows at once.
 */
@Composable
private fun ColumnScope.ColumnValueList(
    state: TableState, column: Int, searched: MutableState<String>, focused: Boolean = false, onSearching: (Boolean) -> Unit = {},
) {
    var values by remember(column) { mutableStateOf<ColumnValues?>(null) }
    val others = (state.filters - column).toMap() to (state.valueFilters - column).toMap()
    LaunchedEffect(column, state.editor.revision, state.header, others) { values = state.columnValues(column) ?: values }
    var search by searched
    val filter = state.valueFilters[column] ?: ValueFilter.ALL
    val all = values
    // The values the search finds, by their place in the list: worked out again only as the search or the values change.
    val found = remember(all, search) {
        if (all == null) IntArray(0)
        else if (search.isEmpty()) IntArray(all.size) { it }
        else (0 until all.size).filter { all.values[it].contains(search, ignoreCase = true) }.toIntArray()
    }
    SearchField(search, { search = it }, "Search the values".loc, Modifier.fillMaxWidth().onFocusChanged { onSearching(it.hasFocus) }, focused = focused)
    if (all == null || found.isEmpty()) {
        Text(if (all == null) "Counting the values".loc else "No value holds that".loc, Modifier.padding(horizontal = 6.dp, vertical = 5.dp), color = Ditto.colors.onSurfaceVariant)
        return
    }
    // Over a hundred thousand values this is a pass over them all: only as they, the search or the filter change.
    val allShown = remember(found, filter) { found.all { filter.matches(all.values[it]) } }
    val rows = remember(found) { found.sumOf { all.counts[it] } }
    Column {
        ValueRow(if (search.isEmpty()) "Select all".loc else "Select all found".loc, rows, allShown) {
            state.filterValues(column, filter.withAll(found.map { all.values[it] }, shown = !allShown))
        }
        val list = rememberLazyListState()
        ScrollHints(list, Modifier.fillMaxWidth().heightIn(max = VALUES_SHOWN)) {
            LazyColumn(Modifier.fillMaxWidth().middleScroll(list), list) {
                items(found.size) { i ->
                    val value = all.values[found[i]]
                    ValueRow(if (value.isEmpty()) "(empty)".loc else value.replace('\n', '⏎'), all.counts[found[i]], filter.matches(value)) {
                        state.filterValues(column, filter.with(value, shown = !filter.matches(value)))
                    }
                }
            }
        }
    }
}

private val VALUES_SHOWN = 280.dp

/** One line of a value list: its box, the value, how many rows hold it; a press anywhere on it turns the box. */
@Composable
private fun ValueRow(text: String, count: Int, checked: Boolean, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().pressable(RoundedCornerShape(6.dp), onClick = toggle).heightIn(min = 32.dp).padding(horizontal = 6.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Checkbox(checked, { toggle() }, text)
        Text(text, Modifier.weight(1f))
        Text(count.toString(), style = Ditto.type.caption, color = Ditto.colors.onSurfaceVariant)
    }
}
