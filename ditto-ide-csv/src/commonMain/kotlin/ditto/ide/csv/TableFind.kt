package ditto.ide.csv

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.isycat.compose.ditto.SwitchRow
import ditto.ide.ACTION_PANEL_MARGIN
import ditto.ide.ACTION_PANEL_WIDTH
import ditto.ide.FindCount
import ditto.ide.FindPanel
import kotlinx.coroutines.launch
import toolkit.text.loc

/** Where a table's find and filter panels stand: at its right, over the cells, of which neither moves any. */
internal fun BoxScope.actionPanel(): Modifier = Modifier.align(Alignment.TopEnd).padding(ACTION_PANEL_MARGIN).widthIn(max = ACTION_PANEL_WIDTH).fillMaxWidth()

/**
 * Find over every cell, floating at the table's right ([FindPanel]), with a switch showing only the rows that match.
 * Enter goes to the next match, Shift+Enter the one before, Escape goes back to the table.
 */
@Composable
internal fun BoxScope.TableFindPanel(state: TableState, backToTable: () -> Unit) {
    if (!state.findShown) return
    val work = rememberCoroutineScope()
    fun step(forward: Boolean) {
        state.nextMatch(state.caret, forward)?.let { state.select(it) }
    }
    fun close() {
        state.showFind(false)
        backToTable()
    }
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        when {
            event.key == Key.Enter || event.key == Key.NumPadEnter -> step(!event.isShiftPressed)
            event.key == Key.Escape -> close()
            event.isAltPressed && event.key == Key.C -> state.find = state.find.copy(matchCase = !state.find.matchCase)
            event.isAltPressed && event.key == Key.W -> state.find = state.find.copy(words = !state.find.words)
            event.isAltPressed && event.key == Key.X -> state.find = state.find.copy(regex = !state.find.regex)
            event.isAltPressed && event.key == Key.R && state.replacing -> state.replaceOne()
            event.isAltPressed && event.key == Key.A && state.replacing -> work.launch { state.replaceAll() }
            else -> return false
        }
        return true
    }
    val rows = state.rows
    val (count, at) = state.matchPosition()
    val searching = state.working && rows == null
    val text = when {
        state.find.text.isEmpty() -> ""
        searching -> "Searching".loc
        count == 0 -> "0 results".loc
        at > 0 -> "$at/$count"
        else -> "{count} result".loc(count, "{count} results")
    }
    FindPanel(
        state.find, { state.find = it }, "Search the cells".loc, state.findOpened, FindCount(text, none = count == 0 && !state.working, wrong = rows?.error, working = searching),
        onStep = ::step, onClose = ::close, onKey = ::key, modifier = actionPanel(),
        replacement = if (state.replacing) state.replacement else null, onReplacement = { state.replacement = it },
        canReplace = !state.editor.readOnly && !state.working && state.busy == null && rows?.matches?.isNotEmpty() == true,
        onReplace = { state.replaceOne() }, onReplaceAll = { work.launch { state.replaceAll() } },
        replaceOff = when {
            state.editor.readOnly -> "The file is read-only".loc
            state.working || state.busy != null -> "Wait until the table is done".loc
            rows?.matches?.isNotEmpty() != true -> "Nothing found to replace".loc
            else -> null
        },
        replaceTip = "Replace in the selected cell and go to the next".loc, replaceAllTip = "Replace in every cell shown, as one step to undo".loc,
    ) {
        SwitchRow("Show only the rows that match".loc, state.onlyMatching, { state.onlyMatching = it })
    }
}
