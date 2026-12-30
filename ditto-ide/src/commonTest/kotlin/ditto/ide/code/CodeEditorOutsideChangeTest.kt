package ditto.ide.code

import ditto.ide.installTestLanguages
import ditto.ide.code.languages.KotlinLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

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

    @Test
    fun aDragTakenBackLeavesNoStep() {
        val start = "stream(rate = 9)\nlife(seconds = 2)\n"
        val editor = CodeEditor(start, KotlinLanguage)
        editor.undo.beginGesture()
        for (rate in listOf("10", "11", "120", "8", "9")) editor.setText("stream(rate = $rate)\nlife(seconds = 2)\n", "Set rate", "rate")
        editor.undo.endGesture()
        assertEquals(start, editor.text)
        assertEquals(0, editor.undo.history.size)
        assertFalse(editor.undo.canRedo)
        assertFalse(editor.undo.isDirty)
    }

    @Test
    fun aDragTakenBackAfterChangesInSeveralPlacesLeavesNoStep() {
        val start = "a = 109\nb = 5\n"
        val editor = CodeEditor(start, KotlinLanguage)
        editor.undo.beginGesture()
        // Each change touches other characters than the one before, as a value and another written with it do.
        for (next in listOf("a = 209\nb = 5\n", "a = 208\nb = 5\n", "a = 208\nb = 55\n", "a = 8\nb = 55\n", start)) editor.setText(next, "Set a", "a")
        editor.undo.endGesture()
        assertEquals(0, editor.undo.history.size)
    }

    @Test
    fun aDragThatEndsElsewhereKeepsItsStep() {
        val start = "a = 109\nb = 5\n"
        val editor = CodeEditor(start, KotlinLanguage)
        editor.undo.beginGesture()
        for (next in listOf("a = 209\nb = 5\n", "a = 208\nb = 55\n", "a = 109\nb = 55\n")) editor.setText(next, "Set a", "a")
        editor.undo.endGesture()
        assertEquals(1, editor.undo.history.size)
        editor.undo.undo()
        assertEquals(start, editor.text)
    }

    @Test
    fun aDragTakenBackKeepsTheStepBeforeIt() {
        val editor = CodeEditor("a = 1\n", KotlinLanguage)
        editor.setText("a = 2\n", "Set a", "a")
        editor.undo.beginGesture()
        editor.setText("a = 3\n", "Set a", "a")
        editor.setText("a = 2\n", "Set a", "a")
        editor.undo.endGesture()
        assertEquals(1, editor.undo.history.size)
        editor.undo.undo()
        assertEquals("a = 1\n", editor.text)
    }

    @Test
    fun aDragTakenBackStraightAfterTypingLeavesOnlyTheTypingStep() {
        val editor = CodeEditor("a = 1\n", KotlinLanguage)
        CodeActions.type(editor, "x")
        val typed = editor.text
        editor.undo.beginGesture()
        for (value in listOf("2", "3", "4")) editor.setText(typed.replace("1", value), "Set a", "a")
        editor.setText(typed, "Set a", "a")
        editor.undo.endGesture()
        assertEquals(1, editor.undo.history.size)
        editor.undo.undo()
        assertEquals("a = 1\n", editor.text)
    }

    @Test
    fun typingAfterAGestureElsewhereOnTheStackFoldsIntoOneStep() {
        val editor = CodeEditor("a = 1\n", KotlinLanguage)
        CodeActions.type(editor, "x")
        // A drag of something else that shares the stack, which changes nothing here.
        editor.undo.beginGesture()
        editor.undo.endGesture()
        CodeActions.type(editor, "y")
        CodeActions.type(editor, "z")
        assertEquals(2, editor.undo.history.size)
    }

    @Test
    fun textCachesSmallFilesReleasesOnEditSkipsCachingLargeFilesAndReloadUpdatesIndent() {
        val small = CodeEditor("fun a() {\n  return\n}\n", KotlinLanguage)
        val first = small.text
        assertEquals(first, small.text)
        small.setText("fun a() {\n    return\n}\n", EditKind.RELOAD)
        assertEquals("    ", small.indent, "RELOAD detects new indentation from buffer")
        assertEquals("fun a() {\n    return\n}\n", small.text)
        small.close()

        // Large edited shared buffer (e.g. anotherView on >256 KB file) constructs cleanly and reads fresh text.
        val largeBuffer = TextBuffer("val x = 1\n".repeat(30_000))
        largeBuffer.replace(Place(0, 8), Place(0, 9), "2")
        val largeView = CodeEditor(largeBuffer, KotlinLanguage)
        assertEquals('2', largeView.text[8])
        largeBuffer.replace(Place(0, 8), Place(0, 9), "3")
        assertEquals('3', largeView.text[8])
        largeView.close()
    }
}
