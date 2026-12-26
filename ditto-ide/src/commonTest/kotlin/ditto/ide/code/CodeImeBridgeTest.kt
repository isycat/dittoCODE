package ditto.ide.code

import ditto.ide.installTestLanguages
import androidx.compose.ui.text.input.BackspaceCommand
import androidx.compose.ui.text.input.CommitTextCommand
import androidx.compose.ui.text.input.DeleteSurroundingTextCommand
import androidx.compose.ui.text.input.FinishComposingTextCommand
import androidx.compose.ui.text.input.SetComposingTextCommand
import androidx.compose.ui.text.input.SetSelectionCommand
import ditto.ide.code.languages.KotlinLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CodeImeBridgeTest {
    init {
        installTestLanguages()
    }


    @Test
    fun mobileImeCompositionAndAutocompleteReplacesWithoutDuplication() {
        val editor = CodeEditor("", KotlinLanguage)
        val typed = mutableListOf<String>()
        val bridge = CodeImeBridge(editor) { typed += it }

        // User types "pri" via Android IME composing, then taps "println" suggestion.
        bridge.textFieldValue()
        bridge.applyCommands(listOf(SetSelectionCommand(0, 0), SetComposingTextCommand("p", 1)))
        assertEquals("p", editor.text)
        bridge.applyCommands(listOf(SetSelectionCommand(0, 1), SetComposingTextCommand("pr", 1)))
        assertEquals("pr", editor.text)
        bridge.applyCommands(listOf(SetSelectionCommand(0, 2), SetComposingTextCommand("pri", 1)))
        assertEquals("pri", editor.text)
        bridge.applyCommands(listOf(SetSelectionCommand(0, 3), CommitTextCommand("println", 1)))

        assertEquals("println", editor.text)
        assertNull(bridge.composingRange)
        assertEquals(Place(0, 7), editor.primary.caret)
    }

    @Test
    fun mobileImeInsideQuotesDoesNotDuplicateWordsOrScramblePairs() {
        val editor = CodeEditor("val s = ", KotlinLanguage)
        editor.selectOne(Place(0, 8))
        val bridge = CodeImeBridge(editor) {}

        // Typing opening quote auto-pairs cleanly.
        bridge.textFieldValue()
        bridge.applyCommands(listOf(SetSelectionCommand(8, 8), CommitTextCommand("\"", 1)))
        assertEquals("val s = \"\"", editor.text)
        assertEquals(Place(0, 9), editor.primary.caret)

        // IME composes "ahhd" inside quotes and commits autocorrect "hello".
        bridge.textFieldValue()
        bridge.applyCommands(listOf(SetSelectionCommand(9, 9), SetComposingTextCommand("ahhd", 1)))
        assertEquals("val s = \"ahhd\"", editor.text)
        bridge.applyCommands(listOf(SetSelectionCommand(9, 13), CommitTextCommand("hello", 1)))
        assertEquals("val s = \"hello\"", editor.text)
        assertEquals(Place(0, 14), editor.primary.caret)
    }

    @Test
    fun aCaretToldLateDoesNotMoveTheEditorsBackWhileTyping() {
        val editor = CodeEditor("", KotlinLanguage)
        val bridge = CodeImeBridge(editor) {}
        var settled = editor.revision
        bridge.isTextSettled = { editor.revision == settled }
        for (letter in "val") {
            bridge.applyCommands(listOf(CommitTextCommand(letter.toString(), 1)))
            // The browser's caret, from before the letter.
            bridge.textFieldValue()
            bridge.applyCommands(listOf(SetSelectionCommand(0, 0)))
        }
        assertEquals("val", editor.text)
        assertEquals(Place(0, 3), editor.primary.caret)
        // Once the browser has the text, its caret is one a person moved.
        settled = editor.revision
        bridge.applyCommands(listOf(SetSelectionCommand(1, 1)))
        assertEquals(Place(0, 1), editor.primary.caret)
    }

    @Test
    fun singleCharacterCommitPreservesAutoPairingAndStepOver() {
        val editor = CodeEditor("foo", KotlinLanguage)
        editor.selectOne(Place(0, 3))
        val bridge = CodeImeBridge(editor) {}

        bridge.textFieldValue()
        bridge.applyCommands(listOf(SetSelectionCommand(3, 3), CommitTextCommand("(", 1)))
        assertEquals("foo()", editor.text)
        assertEquals(Place(0, 4), editor.primary.caret)

        bridge.textFieldValue()
        bridge.applyCommands(listOf(SetSelectionCommand(4, 4), CommitTextCommand(")", 1)))
        assertEquals("foo()", editor.text)
        assertEquals(Place(0, 5), editor.primary.caret)
    }

    @Test
    fun backspaceAtColumnZeroJoinsPreviousLine() {
        val editor = CodeEditor("val a = 1\nval b = 2", KotlinLanguage)
        editor.selectOne(Place(1, 0))
        val bridge = CodeImeBridge(editor) {}

        val tfv = bridge.textFieldValue()
        assertEquals(10, tfv.selection.start)
        bridge.applyCommands(listOf(SetSelectionCommand(10, 10), BackspaceCommand()))
        assertEquals("val a = 1val b = 2", editor.text)
        assertEquals(Place(0, 9), editor.primary.caret)
    }

    @Test
    fun deleteSurroundingAndFinishComposingWorkCleanly() {
        val editor = CodeEditor("abcdef", KotlinLanguage)
        editor.selectOne(Place(0, 3))
        val bridge = CodeImeBridge(editor) {}

        bridge.textFieldValue()
        bridge.applyCommands(listOf(SetComposingTextCommand("XY", 1)))
        assertEquals("abcXYdef", editor.text)
        bridge.applyCommands(listOf(FinishComposingTextCommand()))
        assertNull(bridge.composingRange)
        bridge.applyCommands(listOf(DeleteSurroundingTextCommand(2, 1)))
        assertEquals("abcef", editor.text)
    }

    @Test
    fun finalBlankLineTypingDoesNotJumpToPreviousLine() {
        val editor = CodeEditor("println(1)\n", KotlinLanguage)
        editor.selectOne(Place(1, 0))
        val bridge = CodeImeBridge(editor) {}

        // Trailing newline exposes a space sentinel strictly after the selection so contenteditable keeps line 2.
        val tfv = bridge.textFieldValue()
        assertEquals("println(1)\n ", tfv.text)
        assertEquals(11, tfv.selection.start)
        assertEquals(11, tfv.selection.end)

        // Even if the browser reports a collapsed offset clamped onto line 0 (10, 10), typing stays on line 1.
        bridge.applyCommands(listOf(SetSelectionCommand(10, 10), CommitTextCommand("x", 1)))
        assertEquals("println(1)\nx", editor.text)
        assertEquals(Place(1, 1), editor.primary.caret)
    }

    @Test
    fun chromeSingleCharBackspaceDeletesPairedBrackets() {
        val editor = CodeEditor("println()", KotlinLanguage)
        editor.selectOne(Place(0, 8))
        val bridge = CodeImeBridge(editor) {}

        bridge.textFieldValue()
        bridge.applyCommands(listOf(SetSelectionCommand(7, 8), BackspaceCommand()))
        assertEquals("println", editor.text)
        assertEquals(Place(0, 7), editor.primary.caret)
    }

    @Test
    fun singleCharTypingOverSelectionWrapsWithBracketsOrQuotes() {
        val editor = CodeEditor("hello", KotlinLanguage)
        editor.selectOne(Place(0, 0), Place(0, 5))
        val bridge = CodeImeBridge(editor) {}

        bridge.textFieldValue()
        bridge.applyCommands(listOf(SetSelectionCommand(0, 5), CommitTextCommand("(", 1)))
        assertEquals("(hello)", editor.text)
        assertEquals(Place(0, 1), editor.primary.anchor)
        assertEquals(Place(0, 6), editor.primary.caret)

        bridge.textFieldValue()
        bridge.applyCommands(listOf(SetSelectionCommand(1, 6), CommitTextCommand("\"", 1)))
        assertEquals("(\"hello\")", editor.text)
    }
}
