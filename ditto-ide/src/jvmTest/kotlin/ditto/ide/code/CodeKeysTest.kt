package ditto.ide.code

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Keys of the code editor that hand off to its owner rather than edit. */
@OptIn(InternalComposeUiApi::class)
class CodeKeysTest {
    private val view = object : KeyView {
        override val lineHeight = 16f
        override val linesInSight = 20

        override fun scrollBy(dx: Float, dy: Float) {}
    }

    @Test
    fun ctrlEnterGoesToTheDefinitionAsCtrlClickDoes() {
        val editor = CodeEditor("val a = 1\nval b = a\n", Language.forFile("x.kt"))
        editor.selectOne(Place(1, 8))
        val went = ArrayList<Place>()
        val ctrlEnter = KeyEvent(Key.Enter, KeyEventType.KeyDown, isCtrlPressed = true)
        assertTrue(CodeKeys.handle(editor, ctrlEnter, view, {}, { went += it }))
        assertEquals(listOf(Place(1, 8)), went)
        assertEquals("val a = 1\nval b = a\n", editor.text, "no line is added")
        // Enter alone still breaks the line.
        CodeKeys.handle(editor, KeyEvent(Key.Enter, KeyEventType.KeyDown), view, {}, { went += it })
        assertEquals(4, editor.text.lines().size, "Enter alone breaks the line")
        assertEquals(1, went.size)
    }

    @Test
    fun jvmTypesOnceOnKeyTypedAndNeverDuplicatesOnKeyDown() {
        val editor = CodeEditor("", Language.PLAIN)
        val typed = ArrayList<String>()
        // AWT sends KEY_PRESSED (KeyDown) with the char, then KEY_TYPED (Unknown) with the char.
        CodeKeys.handle(editor, KeyEvent(Key.A, KeyEventType.KeyDown, codePoint = 'a'.code), view, typed::add, null)
        assertEquals("", editor.text, "KeyDown alone does not type on the JVM")
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = 'a'.code), view, typed::add, null))
        assertEquals("a", editor.text)
        assertEquals(listOf("a"), typed)
    }
}
