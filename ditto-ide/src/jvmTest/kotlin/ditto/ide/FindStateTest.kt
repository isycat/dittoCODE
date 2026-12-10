package ditto.ide

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlinx.coroutines.runBlocking
import ditto.ide.code.CodeEditor
import ditto.ide.code.FindQuery
import ditto.ide.code.Language
import ditto.ide.code.Place
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The find bar's behaviour in an editor, as IntelliJ's: what it finds, selects, steps to and replaces. */
@OptIn(InternalComposeUiApi::class)
class FindStateTest {
    private fun editor(text: String) = CodeEditor(text, Language.forFile("x.kt"))

    private fun selected(editor: CodeEditor) = editor.selected(editor.primary)

    @Test
    fun ctrlFTakesTheSelectionAndTypingSelectsTheFirstMatchFromThere() = runBlocking<Unit> {
        val editor = editor("val a = 1\nval b = a + a\nval c = b\n")
        val find = FindState(editor)
        editor.selectOne(Place(1, 4), Place(1, 5))
        assertTrue(find.editorKey(KeyEvent(Key.F, KeyEventType.KeyDown, isCtrlPressed = true)))
        assertTrue(find.visible)
        assertEquals("b", find.query.text, "the selection on one line is what to look for")
        find.search(newQuery = true)
        assertEquals(2, find.found.size)
        assertEquals(0, find.current, "the first from where the search began")
        find.change(FindQuery("a", words = true))
        find.search(newQuery = true)
        assertEquals(3, find.found.size)
        assertEquals(1, find.current, "from the search's start, line 2, not the file's")
        assertEquals(Place(1, 8), editor.primary.start)
        assertNotNull(editor.found, "the editor shows the matches")
    }

    @Test
    fun enterAndShiftEnterGoRound() = runBlocking<Unit> {
        val editor = editor("x x x")
        val find = FindState(editor)
        find.open(replace = false)
        find.change(FindQuery("x"))
        find.search(newQuery = true)
        assertEquals(0, find.current)
        find.step(forward = true)
        find.step(forward = true)
        assertEquals(2, find.current)
        find.step(forward = true)
        assertEquals(0, find.current, "past the last, the first")
        find.step(forward = false)
        assertEquals(2, find.current, "before the first, the last")
    }

    @Test
    fun altRReplacesTheSelectedMatchThenSelectsTheNext() = runBlocking<Unit> {
        val editor = editor("setX(1); setY(2); setZ(3)")
        val find = FindState(editor)
        find.open(replace = true)
        find.change(FindQuery("set(\\w)\\((\\d)\\)", regex = true))
        find.search(newQuery = true)
        find.replacement = "$1 = $2"
        find.replaceOne()
        assertEquals("X = 1; setY(2); setZ(3)", editor.text)
        assertEquals("setY(2)", selected(editor), "the next match is selected")
        find.replaceAll()
        assertEquals("X = 1; Y = 2; Z = 3", editor.text)
        editor.undo.undo()
        assertEquals("X = 1; setY(2); setZ(3)", editor.text, "replace all undoes as one step")
    }

    @Test
    fun aBadRegexSaysSoAndEscapeClosesTheBar() = runBlocking<Unit> {
        val editor = editor("a(b")
        val find = FindState(editor)
        find.open(replace = false)
        find.change(FindQuery("(b", regex = true))
        find.search(newQuery = true)
        assertNotNull(find.found.error)
        assertTrue(find.fieldKey(KeyEvent(Key.Escape, KeyEventType.KeyDown)) {})
        assertTrue(!find.visible)
        assertNull(editor.found, "its matches go with it")
    }

    @Test
    fun altKeysToggleCaseWordsAndRegex() {
        val find = FindState(editor("a"))
        find.open(replace = false)
        find.fieldKey(KeyEvent(Key.C, KeyEventType.KeyDown, isAltPressed = true)) {}
        find.fieldKey(KeyEvent(Key.W, KeyEventType.KeyDown, isAltPressed = true)) {}
        find.fieldKey(KeyEvent(Key.X, KeyEventType.KeyDown, isAltPressed = true)) {}
        assertEquals(FindQuery("", matchCase = true, words = true, regex = true), find.query)
    }
}
