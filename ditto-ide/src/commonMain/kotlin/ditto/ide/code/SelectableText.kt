package ditto.ide.code

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import ditto.ide.Disk
import toolkit.text.loc
import toolkit.ui.MenuItem
import toolkit.ui.PopupMenu
import toolkit.ui.WindowPlace
import toolkit.ui.windowPlace

/**
 * Selectable text container on every target.
 *
 * On Kotlin/Native (Windows, Linux, macOS), Compose Foundation's `SelectionManager.onKeyEvent` calls an unimplemented
 * `isCopyKeyEvent` stub (`NotImplementedError`), aborting the process on any key event while focused. On native targets
 * this intercepts keys in `onPreviewKeyEvent`, handling copy, select-all and clear before `SelectionManager.onKeyEvent`
 * can run. A right click opens the program's own menu, on every target.
 */
@Composable
fun SelectableText(
    modifier: Modifier = Modifier,
    clipboard: CodeClipboard = systemClipboard,
    content: @Composable () -> Unit,
) {
    val state = rememberSelectionState()
    val place = remember { WindowPlace() }
    var menuAt by remember { mutableStateOf<IntOffset?>(null) }
    val copy = {
        val text = state.selectedTexts.joinToString("\n") { it.text }
        if (text.isNotEmpty()) clipboard.text = text
    }
    menuAt?.let { at ->
        PopupMenu(
            listOf(
                MenuItem("Copy".loc, enabled = state.selectedTexts.any { it.text.isNotEmpty() }) { copy() },
                MenuItem("Select all".loc) { state.selectAll() },
            ),
            onDismiss = { menuAt = null }, at = at,
        )
    }
    // The program's own menu, seen before the text's, which each platform draws in a look of its own.
    val clicked = modifier.windowPlace(place).pointerInput(place) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Press || !event.buttons.isSecondaryPressed || event.buttons.isPrimaryPressed) continue
                menuAt = place.at(event.changes.first().position)
                event.changes.forEach { it.consume() }
            }
        }
    }
    if (!typesOnKeyDown) {
        SelectionContainer(state = state, modifier = clicked, content = content)
        return
    }
    SelectionContainer(
        state = state,
        modifier = clicked.onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown) {
                val primary = if (Disk.mac) event.isMetaPressed && !event.isCtrlPressed else event.isCtrlPressed && !event.isMetaPressed
                val copies = event.key == Key.Copy ||
                    (primary && !event.isAltPressed && !event.isShiftPressed && event.key == Key.C) ||
                    (!Disk.mac && event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed && event.key == Key.Insert)
                val selectAll = primary && !event.isAltPressed && !event.isShiftPressed && event.key == Key.A
                when {
                    copies -> copy()
                    selectAll -> state.selectAll()
                    event.key == Key.Escape -> state.clear()
                }
            }
            true
        },
        content = content,
    )
}
