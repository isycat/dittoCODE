package ditto.ide.table

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import ditto.ide.FindToggles
import ditto.ide.IconAction
import ditto.ide.findIcons
import toolkit.text.loc
import toolkit.ui.Button
import toolkit.ui.Icons
import toolkit.ui.IconButton
import toolkit.ui.Label
import toolkit.ui.TextInput
import toolkit.ui.Theme
import toolkit.ui.Tip

/**
 * Find over every cell, with the code editor's case, words and regular expression toggles: its count, the match the
 * caret is on, next and previous, and a toggle showing only the rows that match. Enter goes to the next match,
 * Shift+Enter the one before, Esc goes back to the table.
 */
@Composable
fun TableFindBar(state: TableState, backToTable: () -> Unit) {
    if (!state.findShown) return
    val field = remember { FocusRequester() }
    LaunchedEffect(state.findOpened) { field.requestFocus() }
    val colors = Theme.colors
    val icons = findIcons()
    val work = rememberCoroutineScope()
    fun step(forward: Boolean) {
        state.nextMatch(state.caret, forward)?.let { state.select(it) }
    }
    fun close() {
        state.showFind(false)
        backToTable()
    }
    Column(
        Modifier.fillMaxWidth().background(colors.header).padding(horizontal = 8.dp, vertical = 4.dp).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                event.key == Key.Enter || event.key == Key.NumPadEnter -> step(!event.isShiftPressed)
                event.key == Key.Escape -> close()
                event.isAltPressed && event.key == Key.C -> state.find = state.find.copy(matchCase = !state.find.matchCase)
                event.isAltPressed && event.key == Key.W -> state.find = state.find.copy(words = !state.find.words)
                event.isAltPressed && event.key == Key.X -> state.find = state.find.copy(regex = !state.find.regex)
                event.isAltPressed && event.key == Key.R && state.replacing -> state.replaceOne()
                event.isAltPressed && event.key == Key.A && state.replacing -> work.launch { state.replaceAll() }
                else -> return@onPreviewKeyEvent false
            }
            true
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(360.dp)) {
                TextInput(
                    state.find.text, { state.find = state.find.copy(text = it) }, placeholder = "Search the cells".loc, live = true,
                    focusRequester = field, selection = androidx.compose.ui.text.TextRange(0, state.find.text.length),
                    trailing = { Row(verticalAlignment = Alignment.CenterVertically) { FindToggles(state.find) { state.find = it } } },
                )
            }
            Spacer(Modifier.width(10.dp))
            val rows = state.rows
            val (count, at) = state.matchPosition()
            val error = rows?.error
            val text = when {
                error != null -> "Bad regex".loc
                state.find.text.isEmpty() -> ""
                state.working && rows == null -> "Searching".loc
                count == 0 -> "0 results".loc
                at > 0 -> "$at/$count"
                else -> "{count} result".loc(count, "{count} results")
            }
            Label(text, style = Theme.type.small, color = if (error != null || (count == 0 && state.find.text.isNotEmpty() && !state.working)) colors.error else colors.textSecondary)
            Spacer(Modifier.width(8.dp))
            IconAction(icons.up, "Previous occurrence (Shift+Enter)".loc) { step(forward = false) }
            IconAction(icons.down, "Next occurrence (Enter)".loc) { step(forward = true) }
            Spacer(Modifier.width(4.dp))
            IconButton(Icons.Filter, "Show only the rows that match".loc, selected = state.onlyMatching, size = 24.dp) { state.onlyMatching = !state.onlyMatching }
            Spacer(Modifier.weight(1f))
            IconAction(icons.close, "Close (Escape)".loc) { close() }
        }
        if (state.replacing) {
            val replaceField = remember { FocusRequester() }
            val canReplace = !state.editor.readOnly && !state.working && (state.rows?.matches?.isNotEmpty() == true)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(360.dp)) {
                    TextInput(state.replacement, { state.replacement = it }, placeholder = "Replace".loc, live = true, focusRequester = replaceField)
                }
                Spacer(Modifier.width(10.dp))
                Tip("Replace in the selected cell and go to the next (Alt+R)".loc) {
                    Button("Replace".loc, enabled = canReplace) { state.replaceOne() }
                }
                Spacer(Modifier.width(6.dp))
                Tip("Replace in every cell shown, as one step to undo (Alt+A)".loc) {
                    Button("Replace All".loc, enabled = canReplace && state.busy == null) { work.launch { state.replaceAll() } }
                }
            }
        }
    }
}

/** The table's line at its foot: where the caret is, the selection's count, sum and average, how many rows show. */
@Composable
fun TableStatus(state: TableState) {
    val colors = Theme.colors
    val caret = state.caret
    val shown = state.rowCount
    val all = maxOf(0, state.index.size - state.headerRecords)
    Label(
        "Row {row}, {column}".loc("row" to (if (shown == 0) 0 else state.recordOf(caret.row) + 1 - state.headerRecords), "column" to state.columnName(caret.column)),
        style = Theme.type.small, color = colors.textSecondary,
    )
    val (from, to) = state.selected
    if (from != to) {
        Spacer(Modifier.width(12.dp))
        // Worked out again only as the selection or the text changes, not as the status line draws.
        val (filled, numbers, sum) = androidx.compose.runtime.remember(from, to, state.editor.revision, state.structure) { state.selectionSums() }
        val text = when {
            filled < 0 -> "{count} cells".loc("count" to ((to.row - from.row + 1).toLong() * (to.column - from.column + 1)))
            numbers > 0 -> "Count {count}, sum {sum}, average {average}".loc("count" to filled, "sum" to number(sum), "average" to number(sum / numbers))
            else -> "Count {count}".loc("count" to filled)
        }
        Label(text, style = Theme.type.small, color = colors.textSecondary)
    }
    Spacer(Modifier.width(12.dp))
    Label(
        if (shown == all) "{count} row".loc(all, "{count} rows") else "{shown} of {count} rows".loc("shown" to shown, "count" to all),
        style = Theme.type.small, color = colors.textMuted,
    )
    val busy = state.busy
    if (busy != null || state.working) {
        Spacer(Modifier.width(12.dp))
        Label(busy ?: "Working out the rows".loc, style = Theme.type.small, color = colors.textMuted)
    }
}

/** [value] as the status shows a sum: whole where it is, else to at most 6 places. */
private fun number(value: Double): String =
    if (value == kotlin.math.floor(value) && kotlin.math.abs(value) < 1e15) value.toLong().toString()
    else java.math.BigDecimal(value).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString()
