package ditto.ide.code

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import ditto.ide.Disk
import kotlin.test.Test
import kotlin.test.assertEquals

/** Native `SelectionContainer` must not crash on key events (`isCopyKeyEvent` stub) and must support copy/select-all. */
@OptIn(InternalComposeUiApi::class)
class SelectableTextNativeTest {
    @Test
    fun keyEventsInFocusedSelectableTextDoNotCrashAndCopyWorks() {
        val clipboard = object : CodeClipboard {
            override var text: String? = null
        }
        val scene = ImageComposeScene(400, 120, Density(1f)) {
            SelectableText(Modifier.fillMaxSize(), clipboard = clipboard) {
                Box(Modifier.fillMaxSize()) {
                    BasicText("hello selectable world")
                }
            }
        }
        try {
            var time = 0L
            fun frame() = scene.render(++time * 16_000_000L)
            frame()
            // Click and drag across the text so SelectionContainer takes focus.
            scene.sendPointerEvent(PointerEventType.Press, Offset(4f, 8f), button = PointerButton.Primary)
            frame()
            scene.sendPointerEvent(PointerEventType.Move, Offset(120f, 8f), button = PointerButton.Primary)
            frame()
            scene.sendPointerEvent(PointerEventType.Release, Offset(120f, 8f), button = PointerButton.Primary)
            frame()

            // Plain key event must not throw NotImplementedError: implement native isCopyKeyEvent.
            scene.sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyDown, codePoint = ' '.code))
            scene.sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyUp))
            frame()

            // Select All + Copy copies the full text to the clipboard.
            val mac = Disk.mac
            scene.sendKeyEvent(KeyEvent(Key.A, KeyEventType.KeyDown, isCtrlPressed = !mac, isMetaPressed = mac))
            frame()
            scene.sendKeyEvent(KeyEvent(Key.C, KeyEventType.KeyDown, isCtrlPressed = !mac, isMetaPressed = mac))
            frame()
            assertEquals("hello selectable world", clipboard.text)

            // Escape clears without crashing.
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            frame()
        } finally {
            scene.close()
        }
    }
}
