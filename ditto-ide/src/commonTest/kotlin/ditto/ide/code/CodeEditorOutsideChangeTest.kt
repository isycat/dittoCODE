package ditto.ide.code

import ditto.ide.installTestLanguages
import ditto.ide.code.languages.KotlinLanguage
import kotlin.test.Test
import kotlin.test.assertEquals

/** Text changed from outside the code, as a dial beside it sets a value in it: named steps, a drag of the dial one step. */
class CodeEditorOutsideChangeTest {
    init {
        installTestLanguages()
    }

    @Test
    fun aChangeFromOutsideIsAStepUnderItsOwnNameAndTheCaretStaysWithItsText() {
        val editor = CodeEditor("stream(rate = 9)\nlife(seconds = 2)\n", KotlinLanguage)
        editor.selectOne(editor.buffer.placeOf("stream(rate = 9)\nlife".length))
        editor.setText("stream(rate = 120)\nlife(seconds = 2)\n", "Set Smoke stream how many", "smoke/stream/rate")
        assertEquals("stream(rate = 120)\nlife(seconds = 2)\n", editor.text)
        assertEquals("Set Smoke stream how many", editor.undo.nextUndo?.name)
        assertEquals("stream(rate = 120)\nlife".length, editor.buffer.offsetOf(editor.primary.caret), "the caret stays after the word it was after")
        editor.undo.undo()
        assertEquals("stream(rate = 9)\nlife(seconds = 2)\n", editor.text)
    }

    @Test
    fun changesToTheSameThingWithinOneGestureFoldIntoOneStepAndToAnotherDoNot() {
        val editor = CodeEditor("stream(rate = 9)\nlife(seconds = 2)\n", KotlinLanguage)
        editor.undo.beginGesture()
        for (rate in 10..40) editor.setText("stream(rate = $rate)\nlife(seconds = 2)\n", "Set rate", "rate")
        editor.undo.endGesture()
        assertEquals(1, editor.undo.history.size, "a drag is one step however far it goes")
        editor.setText("stream(rate = 40)\nlife(seconds = 3)\n", "Set life", "life")
        editor.setText("stream(rate = 41)\nlife(seconds = 3)\n", "Set rate", "rate")
        assertEquals(3, editor.undo.history.size, "steps made apart stay apart")
        repeat(3) { editor.undo.undo() }
        assertEquals("stream(rate = 9)\nlife(seconds = 2)\n", editor.text)
        repeat(3) { editor.undo.redo() }
        assertEquals("stream(rate = 41)\nlife(seconds = 3)\n", editor.text)
    }

    @Test
    fun typingAfterAChangeFromOutsideIsAStepOfItsOwn() {
        val editor = CodeEditor("a\n", KotlinLanguage)
        editor.undo.beginGesture()
        editor.setText("ab\n", "Set a", "a")
        editor.undo.endGesture()
        editor.setText("abc\n", EditKind.TYPING)
        assertEquals(2, editor.undo.history.size)
    }
}
