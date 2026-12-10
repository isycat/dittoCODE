package ditto.ide.code

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import ditto.ide.code.languages.MarkdownLanguage
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.ui.spell.SpellChecker
import toolkit.ui.spell.SpellChecking
import kotlin.test.assertEquals

/** A word added to the dictionary, or ignored, stops being underlined at once, with no edit of the text (IDE-13). */
@OptIn(ExperimentalTestApi::class)
class SpellRefreshUiTest {
    private val wrong = mutableSetOf("teh", "wrnog")
    private val checker = object : SpellChecker {
        override val name = "word list"
        override fun misspelled(word: String) = word.lowercase() in wrong
        override fun suggestions(word: String, limit: Int) = listOf("the")
        override fun addToDictionary(word: String) { wrong -= word.lowercase() }
    }

    @AfterEach
    fun uninstall() = SpellChecking.use(null)

    private fun androidx.compose.ui.test.ComposeUiTest.following(editor: CodeEditor): SpellMarks {
        val marks = SpellMarks(editor)
        setContent { LaunchedEffect(Unit) { marks.follow(restMillis = 10) } }
        waitUntil("marks read", 5_000L) { marks.words.size == 2 }
        return marks
    }

    @Test
    fun addingAWordToTheDictionaryClearsItsMarkAtOnce() = runComposeUiTest {
        SpellChecking.use(checker)
        val marks = following(CodeEditor("teh cat wrnog\n", MarkdownLanguage))
        SpellChecking.active!!.addToDictionary("teh")
        waitUntil("marks read", 5_000L) { marks.words.map { it.text } == listOf("wrnog") }
        assertEquals(listOf("wrnog"), marks.words.map { it.text })
    }

    @Test
    fun ignoringAWordClearsItsMarkAtOnce() = runComposeUiTest {
        SpellChecking.use(checker)
        val marks = following(CodeEditor("teh cat wrnog\n", MarkdownLanguage))
        SpellChecking.active!!.ignore("wrnog")
        waitUntil("marks read", 5_000L) { marks.words.map { it.text } == listOf("teh") }
        assertEquals(listOf("teh"), marks.words.map { it.text })
    }
}
