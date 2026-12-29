package ditto.ide.csv

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.IntOffset
import com.isycat.compose.ditto.Dialog
import ditto.ide.DittoParts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.EditorPopup

/**
 * Asks, over the window, before the file is written as the table shows it, saying what becomes of its rows. [work] is the
 * table's, which outlives the question.
 */
@Composable
internal fun ApplyQuestion(state: TableState, work: CoroutineScope, backToTable: () -> Unit) {
    if (!state.asksApply) return
    fun close() {
        state.dropApply()
        backToTable()
    }
    val removed = state.totalRows - state.rowCount
    EditorPopup(onDismissRequest = ::close, focusable = true, at = IntOffset.Zero) {
        DittoParts {
            Dialog(
                "Apply to {file}?".loc("file" to state.name),
                "Apply".loc,
                onMain = { work.launch { state.applyView() }; backToTable() },
                onCancel = ::close,
                about = listOfNotNull(
                    state.sort.takeIf { it.isNotEmpty() }?.let { "The rows are written sorted by {columns}.".loc("columns" to state.sortSaid()) },
                    removed.takeIf { it > 0 }?.let { "{count} filtered-out row is deleted.".loc(it, "{count} filtered-out rows are deleted.") },
                    "Undo brings the file back as it was.".loc,
                ).joinToString("\n"),
                deletes = removed > 0,
                enabled = state.appliable,
            )
        }
    }
}
