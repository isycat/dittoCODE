@file:OptIn(ExperimentalWasmJsInterop::class)

package ditto.ide.code

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compose gives a browser's key that types nothing its number as its character: F12 typed `{`, F2 `q`. */
@OptIn(InternalComposeUiApi::class)
class TypedKeysInBrowserTest {
    private val view = object : KeyView {
        override val lineHeight = 16f
        override val linesInSight = 20

        override fun scrollBy(dx: Float, dy: Float) {}
    }

    @Test
    fun onlyKeysThatTypeACharacterWriteIntoTheCode() {
        val editor = CodeEditor("", Language.PLAIN)
        fun press(key: Key, name: String, codePoint: Int) {
            CodeKeys.handle(editor, KeyEvent(key, KeyEventType.KeyDown, codePoint = codePoint, nativeEvent = pressed(name)), view, {}, null)
        }
        press(Key.F12, "F12", '{'.code)
        press(Key.F2, "F2", 'q'.code)
        press(Key.Unknown, "Dead", 222)
        assertEquals("", editor.text)
        press(Key.Q, "q", 'q'.code)
        press(Key.LeftBracket, "{", '{'.code)
        press(Key.Unknown, "é", 'é'.code)
        // The editor closes the brace itself.
        assertEquals("q{é}", editor.text)
    }
}

private fun pressed(name: String): JsAny = js("new KeyboardEvent('keydown', { key: name })")
