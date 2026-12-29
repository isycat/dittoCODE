package ditto.ide.code

import ditto.ide.installTestLanguages
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.Density
import toolkit.ui.EditorTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Native windows (Win32, X11, AppKit) deliver typed characters on KeyDown, with no separate Unknown event. */
@OptIn(InternalComposeUiApi::class)
class CodeKeysNativeTest {
    init {
        installTestLanguages()
    }

    private val view = object : KeyView {
        override val lineHeight = 16f
        override val linesInSight = 20

        override fun scrollBy(dx: Float, dy: Float) {}
    }

    @Test
    fun typingOnKeyDownInsertsTextAndCallsOnTyped() {
        val editor = CodeEditor("", Language.PLAIN)
        val typed = ArrayList<String>()
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.H, KeyEventType.KeyDown, codePoint = 'H'.code, isShiftPressed = true), view, typed::add, null))
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.I, KeyEventType.KeyDown, codePoint = 'i'.code), view, typed::add, null))
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.Spacebar, KeyEventType.KeyDown, codePoint = ' '.code), view, typed::add, null))
        // Standalone WM_CHAR (IME / Alt+numpad) arrives with Key.Unknown.
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.Unknown, KeyEventType.KeyDown, codePoint = 0x1F600), view, typed::add, null))
        // KeyUp never types.
        assertFalse(CodeKeys.handle(editor, KeyEvent(Key.I, KeyEventType.KeyUp, codePoint = 'i'.code), view, typed::add, null))
        assertEquals("Hi 😀", editor.text)
        assertEquals(listOf("H", "i", " ", "😀"), typed)
    }

    @Test
    fun altGraphTypesWhileCtrlMetaAndPlainAltDoNot() {
        val editor = CodeEditor("", Language.PLAIN)
        val typed = ArrayList<String>()
        // Windows AltGr reports Ctrl and Alt together; typing still inserts the character.
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.Two, KeyEventType.KeyDown, codePoint = '@'.code, isCtrlPressed = true, isAltPressed = true), view, typed::add, null))
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.Seven, KeyEventType.KeyDown, codePoint = '{'.code), view, typed::add, null))
        // Ctrl and Meta shortcuts never insert text even if a code point is present.
        assertFalse(CodeKeys.handle(editor, KeyEvent(Key.Q, KeyEventType.KeyDown, codePoint = 'q'.code, isCtrlPressed = true), view, typed::add, null))
        assertFalse(CodeKeys.handle(editor, KeyEvent(Key.Q, KeyEventType.KeyDown, codePoint = 'q'.code, isMetaPressed = true), view, typed::add, null))
        if (!ditto.ide.Disk.mac) {
            assertFalse(CodeKeys.handle(editor, KeyEvent(Key.F, KeyEventType.KeyDown, codePoint = 'f'.code, isAltPressed = true), view, typed::add, null))
        }
        // Control characters and CHAR_UNDEFINED never insert text.
        assertFalse(CodeKeys.handle(editor, KeyEvent(Key.Unknown, KeyEventType.KeyDown, codePoint = 0xFFFF), view, typed::add, null))
        assertEquals("@{}", editor.text)
        assertEquals(listOf("@", "{"), typed)
    }

    @Test
    fun commandsRunBeforeTypingAndReadOnlyRefusesTyping() {
        val editor = CodeEditor("ab", Language.PLAIN)
        editor.selectOne(Place(0, 2))
        // Backspace carries '\b' (8) on Windows; it deletes rather than typing.
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.Backspace, KeyEventType.KeyDown, codePoint = '\b'.code), view, {}, null))
        assertEquals("a", editor.text)
        // Enter carries '\r' (13) on Windows; it breaks the line rather than typing.
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.Enter, KeyEventType.KeyDown, codePoint = '\r'.code), view, {}, null))
        assertEquals("a\n", editor.text)

        val readOnly = CodeEditor("fixed", Language.PLAIN, readOnly = true)
        assertFalse(CodeKeys.handle(readOnly, KeyEvent(Key.A, KeyEventType.KeyDown, codePoint = 'a'.code), view, {}, null))
        assertEquals("fixed", readOnly.text)
    }

    @Test
    fun focusedCodeViewTypesThroughNativeComposeScene() {
        val editor = CodeEditor("", Language.PLAIN)
        val scene = ImageComposeScene(600, 400, Density(1f)) {
            EditorTheme {
                CodeView(editor, CodeThemes.current, Modifier.fillMaxSize(), takeKeys = 1)
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            scene.sendKeyEvent(KeyEvent(Key.H, KeyEventType.KeyDown, codePoint = 'h'.code))
            scene.sendKeyEvent(KeyEvent(Key.I, KeyEventType.KeyDown, codePoint = 'i'.code))
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown, codePoint = '\r'.code))
            scene.sendKeyEvent(KeyEvent(Key.One, KeyEventType.KeyDown, codePoint = '1'.code))
            scene.render(32_000_000L)
            assertEquals("hi\n1", editor.text)
        } finally {
            scene.close()
        }
    }
}
