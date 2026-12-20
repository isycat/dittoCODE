package ditto.ide.code

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import ditto.ide.Disk

/**
 * Selectable text container on every target.
 *
 * On Kotlin/Native (Windows, Linux, macOS), Compose Foundation's `SelectionManager.onKeyEvent` calls an unimplemented
 * `isCopyKeyEvent` stub (`NotImplementedError`), aborting the process on any key event while focused. On native targets
 * this intercepts keys in `onPreviewKeyEvent`, handling copy, select-all and clear before `SelectionManager.onKeyEvent`
 * can run.
 */
@Composable
fun SelectableText(
    modifier: Modifier = Modifier,
    clipboard: CodeClipboard = systemClipboard,
    content: @Composable () -> Unit,
) {
    if (!typesOnKeyDown) {
        SelectionContainer(modifier = modifier, content = content)
        return
    }
    val state = rememberSelectionState()
    SelectionContainer(
        state = state,
        modifier = modifier.onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown) {
                val primary = if (Disk.mac) event.isMetaPressed && !event.isCtrlPressed else event.isCtrlPressed && !event.isMetaPressed
                val copy = event.key == Key.Copy ||
                    (primary && !event.isAltPressed && !event.isShiftPressed && event.key == Key.C) ||
                    (!Disk.mac && event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed && event.key == Key.Insert)
                val selectAll = primary && !event.isAltPressed && !event.isShiftPressed && event.key == Key.A
                when {
                    copy -> {
                        val text = state.selectedTexts.joinToString("\n") { it.text }
                        if (text.isNotEmpty()) clipboard.text = text
                    }
                    selectAll -> state.selectAll()
                    event.key == Key.Escape -> state.clear()
                }
            }
            true
        },
        content = content,
    )
}
