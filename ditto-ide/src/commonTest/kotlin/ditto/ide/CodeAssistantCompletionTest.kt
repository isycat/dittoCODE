@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package ditto.ide

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeMark
import ditto.ide.code.Place
import ditto.ide.code.languages.KotlinLanguage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodeAssistantCompletionTest {
    init {
        installTestLanguages()
    }


    private val fakeIntelligence = object : CodeIntelligence {
        private val words = listOf("print", "println", "private")

        override fun diagnose(text: String): List<CodeMark> = emptyList()

        override fun complete(text: String, wordStart: Int, offset: Int): List<CodeOffer> {
            val prefix = text.substring(wordStart, offset)
            return words.filter { it.startsWith(prefix) }.map {
                CodeOffer(text = it, kind = CodeSymbolKind.FUNCTION, detail = "()", insert = "$it()", caretAt = it.length + 1)
            }
        }
    }

    @Test
    fun upWrapsToBottomAndDownWrapsToTopAndEscapeCloses() {
        val editor = CodeEditor("pr", KotlinLanguage)
        editor.selectOne(Place(0, 2))
        val completion = CodeAssistantCompletion(editor, fakeIntelligence)
        completion.offer(asked = false)
        val first = assertNotNull(completion.open)
        assertEquals(3, first.offers.size)
        assertEquals(0, first.chosen)

        assertTrue(completion.key(KeyEvent(Key.DirectionUp, KeyEventType.KeyDown)))
        assertEquals(2, completion.open?.chosen)

        assertTrue(completion.key(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown)))
        assertEquals(0, completion.open?.chosen)

        assertTrue(completion.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
        assertNull(completion.open)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun undoNarrowsAndClosesAutoOpenedCompletion() = runTest {
        val editor = CodeEditor("", KotlinLanguage)
        val completion = CodeAssistantCompletion(editor, fakeIntelligence)
        val followJob = launch(UnconfinedTestDispatcher(testScheduler)) { completion.follow() }
        try {
            CodeActions.type(editor, "p")
            completion.typed("p")
            CodeActions.type(editor, "r")
            completion.typed("r")
            assertNotNull(completion.open)

            // Undoing back to empty prefix closes the popup instead of re-offering all symbols.
            editor.undo.undo()
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            testScheduler.runCurrent()
            assertNull(completion.open)
        } finally {
            followJob.cancel()
        }
    }
}
