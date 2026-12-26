package ditto.ide.code

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import ditto.ide.code.kotlin.KotlinFolding
import org.junit.jupiter.api.Test
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyCodes
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The code editor's keys as commands: each family's default key runs its command in an editor with no keymap, the
 * same key does nothing once a keymap answers the command, and running the command does what the key did.
 */
@OptIn(InternalComposeUiApi::class)
class CodeKeyCommandsTest {
    private var scrolled = 0f
    private val view = object : KeyView {
        override val lineHeight = 16f
        override val linesInSight = 3

        override fun scrollBy(dx: Float, dy: Float) {
            scrolled += dy
        }
    }

    private fun editor(readOnly: Boolean = false) = CodeEditor("fun a() {\n    val b = 1\n    return\n}\nlast\n", Language.forFile("x.kt"), readOnly)

    private fun press(editor: CodeEditor, key: Key, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false): Boolean =
        CodeKeys.handle(editor, KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl, isShiftPressed = shift, isAltPressed = alt), view, {}, null)

    @Test
    fun eachDefaultKeyIsOneCommandsAndNoTwoShareOne() {
        val chords = CodeKeyCommands.ALL.flatMap { it.chords }
        assertEquals(chords.size, chords.toSet().size, "no two commands share a default key")
        assertEquals(CodeKeyCommands.ALL.size, CodeKeyCommands.ALL.map { it.id }.toSet().size, "ids are unique")
        assertEquals(6, CodeKeyCommands.ALL.map { it.family }.toSet().size, "six families")
    }

    /** On a Mac, Cmd or Control with Left and Right is the line's start and end, Option with them a word. */
    @Test
    fun aMacsLineAndWordKeys() {
        fun id(chord: KeyChord) = CodeKeyCommands.of(chord, mac = true)?.id
        for (shift in listOf(false, true)) {
            val select = if (shift) "select-" else ""
            val word = if (shift) "select-word" else "caret-word"
            for (chord in listOf(KeyChord(KeyCodes.RIGHT, control = true, shift = shift), KeyChord(KeyCodes.RIGHT, shift = shift, macControl = true), KeyChord(KeyCodes.END, shift = shift))) {
                assertEquals("${select}line-end", id(chord), chord.text(mac = true))
            }
            for (chord in listOf(KeyChord(KeyCodes.LEFT, control = true, shift = shift), KeyChord(KeyCodes.LEFT, shift = shift, macControl = true), KeyChord(KeyCodes.HOME, shift = shift))) {
                assertEquals("${select}line-start", id(chord), chord.text(mac = true))
            }
            assertEquals("$word-right", id(KeyChord(KeyCodes.RIGHT, alt = true, shift = shift)))
            assertEquals("$word-left", id(KeyChord(KeyCodes.LEFT, alt = true, shift = shift)))
        }
        assertEquals("caret-word-right", CodeKeyCommands.of(KeyChord(KeyCodes.RIGHT, control = true), mac = false)?.id)
    }

    @Test
    fun aKeyOfEachFamilyRunsItsCommandWithNoKeymapAndNothingOnceAKeymapAnswersIt() {
        // Moving and selecting.
        var editor = editor()
        editor.selectOne(Place(1, 4))
        assertTrue(press(editor, Key.DirectionRight, shift = true))
        assertEquals(Selection(Place(1, 4), Place(1, 5)), editor.primary.copy(goal = -1))
        assertTrue(press(editor, Key.PageDown))
        assertEquals(Place(4, 0).line, editor.primary.caret.line, "Page Down moves a view's lines")
        assertEquals(48f, scrolled, "and scrolls the view")
        // View.
        assertTrue(press(editor, Key.DirectionDown, ctrl = true))
        assertEquals(64f, scrolled, "Ctrl+Down scrolls a line")
        // Carets.
        editor.selectOne(Place(1, 4))
        assertTrue(press(editor, Key.DirectionDown, ctrl = true, alt = true))
        assertEquals(2, editor.selections.size, "Ctrl+Alt+Down adds a caret")
        assertTrue(press(editor, Key.Escape))
        assertEquals(1, editor.selections.size, "Escape keeps one caret")
        assertFalse(press(editor, Key.Escape), "Escape with one caret goes on to what is round the editor")
        // Lines.
        editor.selectOne(Place(1, 4))
        assertTrue(press(editor, Key.DirectionUp, alt = true))
        assertEquals("    val b = 1", editor.text.lines()[0], "Alt+Up moves the line up")
        // Editing.
        editor = editor()
        editor.selectOne(Place(4, 4))
        assertTrue(press(editor, Key.Backspace))
        assertEquals("las", editor.text.lines()[4])
        assertTrue(press(editor, Key.Z, ctrl = true))
        assertEquals("last", editor.text.lines()[4], "Ctrl+Z undoes")
        // Folding.
        editor.folds.update(KotlinFolding.regions(editor.text))
        assertTrue(editor.folds.all.isNotEmpty(), "the function body folds")
        assertTrue(press(editor, Key.Minus, ctrl = true, shift = true))
        assertTrue(editor.folds.all.all { it.collapsed }, "Ctrl+Shift+Minus collapses every fold")

        // A keymap answering the commands: the keys are its, and the editor leaves them.
        editor = editor()
        editor.keymapCommands = CodeKeyCommands.ALL.mapTo(HashSet()) { it.id }
        editor.selectOne(Place(4, 4))
        for ((key, mods) in listOf(Key.DirectionRight to 0, Key.Backspace to 0, Key.D to 1, Key.DirectionDown to 3, Key.Z to 4)) {
            assertFalse(press(editor, key, ctrl = mods == 1 || mods == 3, alt = mods == 3), "$key is the keymap's")
        }
        assertEquals("fun a() {\n    val b = 1\n    return\n}\nlast\n", editor.text, "nothing was edited")
        assertEquals(Place(4, 4), editor.primary.caret, "nothing moved")
        // Run as the keymap runs it, the command does what its key did.
        assertTrue(CodeKeyCommands["backspace"].perform(editor))
        assertEquals("las", editor.text.lines()[4])
    }

    @Test
    fun aCommandThatWritesDoesNotRunInAReadOnlyEditorAndItsKeyGoesOn() {
        val editor = editor(readOnly = true)
        editor.selectOne(Place(4, 4))
        assertFalse(CodeKeyCommands["backspace"].canRun(editor))
        assertFalse(press(editor, Key.Backspace))
        assertEquals("last", editor.text.lines()[4])
        assertTrue(CodeKeyCommands["caret-left"].canRun(editor), "moving is not writing")
    }
}
