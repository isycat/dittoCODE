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
import kotlinx.coroutines.CompletableDeferred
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

    /** An answer that comes at once, before the word's question has returned, shows as any other does. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anAnswerThatComesAtOnceIsShown() = runTest {
        val compiler = object : CodeIntelligence, AsyncAssistance {
            override val answers = true
            override suspend fun offers(text: String, wordStart: Int, offset: Int) = listOf(CodeOffer("print", CodeSymbolKind.FUNCTION))
            override suspend fun describe(text: String, offset: Int): String? = null
        }
        val editor = CodeEditor("pr", KotlinLanguage)
        editor.selectOne(Place(0, 2))
        val completion = CodeAssistantCompletion(editor, compiler)
        val followJob = launch(UnconfinedTestDispatcher(testScheduler)) { completion.follow() }
        try {
            completion.offer(asked = false)
            assertEquals(listOf("print"), completion.open?.offers?.map { it.text })
        } finally {
            followJob.cancel()
        }
    }

    /** The compiler beside the editor: its offers replace the editor's own once it answers, and stand alone from then on. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun theCompilersOffersReplaceTheEditorsOwn() = runTest {
        val compiler = object : CodeIntelligence by fakeIntelligence, AsyncAssistance {
            override var answers = false
            var reply = CompletableDeferred<List<CodeOffer>>()
            override suspend fun offers(text: String, wordStart: Int, offset: Int) = reply.await().also { answers = true }
            override suspend fun describe(text: String, offset: Int): String? = null
        }
        fun offers(vararg names: String) = names.map { CodeOffer(it, CodeSymbolKind.FUNCTION) }
        val editor = CodeEditor("", KotlinLanguage)
        val completion = CodeAssistantCompletion(editor, compiler)
        val following = launch(UnconfinedTestDispatcher(testScheduler)) { completion.follow() }
        fun type(text: String) {
            CodeActions.type(editor, text)
            completion.typed(text)
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            testScheduler.runCurrent()
        }
        try {
            type("p")
            type("r")
            assertEquals(listOf("print", "println", "private"), completion.offered())
            compiler.reply.complete(offers("prepare", "print"))
            testScheduler.runCurrent()
            assertEquals(listOf("prepare", "print"), completion.offered())

            // Narrowed at once, before the compiler answers.
            compiler.reply = CompletableDeferred()
            type("i")
            assertEquals(listOf("print"), completion.offered())
            compiler.reply.complete(offers("print", "printAll"))
            testScheduler.runCurrent()
            assertEquals(listOf("print", "printAll"), completion.offered())

            // Closed before the compiler answers, it stays closed.
            compiler.reply = CompletableDeferred()
            type("n")
            completion.key(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            compiler.reply.complete(offers("print"))
            testScheduler.runCurrent()
            assertNull(completion.open)
        } finally {
            following.cancel()
        }
    }

    /** The best offer is the chosen one as the word goes on; an offer the arrows went to stays chosen. */
    @Test
    fun theBestOfferIsChosenUntilAnotherIsMovedTo() {
        val better = object : CodeIntelligence by fakeIntelligence {
            override fun complete(text: String, wordStart: Int, offset: Int) =
                (if (offset - wordStart > 2) listOf("sharpen", "short", "shortest") else listOf("short", "shortest")).map { CodeOffer(it, CodeSymbolKind.FUNCTION) }
        }
        fun chosen(move: Boolean): String {
            val editor = CodeEditor("sh", KotlinLanguage)
            editor.selectOne(Place(0, 2))
            val completion = CodeAssistantCompletion(editor, better)
            completion.offer(asked = false)
            if (move) completion.key(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown))
            CodeActions.type(editor, "r")
            completion.offer(asked = false)
            return assertNotNull(completion.open).let { it.offers[it.chosen].text }
        }
        assertEquals("sharpen", chosen(move = false))
        assertEquals("shortest", chosen(move = true))
    }

    private fun CodeAssistantCompletion.offered() = open?.offers?.map { it.text }
}
