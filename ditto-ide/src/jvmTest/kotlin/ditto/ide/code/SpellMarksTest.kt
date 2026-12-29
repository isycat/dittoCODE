package ditto.ide.code

import kotlinx.coroutines.runBlocking
import ditto.ide.markdown.MarkdownLanguage
import org.junit.jupiter.api.Test
import toolkit.ui.spell.SpellChecker
import toolkit.ui.spell.SpellSession
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpellMarksTest {
    private val wrong = setOf("teh", "wrnog", "teext", "fenced", "inlinecode")
    private val session = SpellSession(object : SpellChecker {
        override val name = "word list"
        override fun misspelled(word: String) = word.lowercase() in wrong
        override fun suggestions(word: String, limit: Int) = listOf("the")
        override fun addToDictionary(word: String) {}
    })

    @Test
    fun markdownProseIsCheckedAndCodeLinksAndTagsAreNot() {
        val text = "teh prose\n\n```\nfenced wrnog\n```\n\nuse `inlinecode` and [teext](http://wrnog.example/teh) <b class=\"teh\">x</b>\n"
        val regions = SpellRegions.markdown(text)
        val read = regions.joinToString("|") { text.substring(it) }
        assertTrue("fenced" !in read && "inlinecode" !in read && "wrnog" !in read && "class" !in read, read)
        assertTrue("teh prose" in read && "teext" in read, read)
    }

    @Test
    fun anEditorsMisspelledWordsComeBackAsMarksWhereTheyLieAndOnlyWhileTheTextIsTheOneRead() {
        val editor = CodeEditor("teh cat\nsecond wrnog line\n", MarkdownLanguage)
        val marks = SpellMarks(editor)
        runBlocking { marks.read(session, editor.revision) }
        assertEquals(listOf("teh", "wrnog"), marks.words.map { it.text })
        val found = marks.marks()
        kotlin.test.assertSame(found, marks.marks(), "repeated marks() calls at the same revision reuse the cached list")
        assertEquals(listOf(Place(0, 0), Place(1, 7)), found.map { it.start })
        assertEquals(Place(0, 3), found.first().end)
        assertTrue(found.all { it.spelling && !it.error })
        assertEquals("teh", marks.wordAt(0)?.text)
        assertEquals("teh", marks.wordAt(2)?.text)
        assertEquals("teh", marks.wordAt(3)?.text)
        assertEquals(null, marks.wordAt(4))
        assertEquals(null, marks.wordAt(5))
        assertEquals("wrnog", marks.wordAt(15)?.text)
        assertEquals("wrnog", marks.wordAt(20)?.text)
        assertEquals(null, marks.wordAt(21))
        assertEquals(null, marks.wordAt(-1))
        editor.selectOne(Place(0, 0))
        CodeActions.type(editor, "x")
        assertEquals(emptyList(), marks.marks(), "the text moved on, so what was read is not drawn")
        session.ignore("wrnog")
        runBlocking { marks.read(session, editor.revision) }
        assertEquals(emptyList(), marks.words, "xteh is not on the list, and wrnog is ignored")
    }

    @Test
    fun inCodeOnlyCommentsAndStringsAreChecked() {
        val text = "// teh comment\nval teh = \"wrnog here\"\nval wrnog = 1\n"
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        // Colouring reads a slice at a time: all of it is read before looking at what is a comment or a string.
        for (line in 0 until editor.buffer.lineCount) editor.highlighter.tokens(line, budgetNanos = Long.MAX_VALUE / 2)
        val marks = SpellMarks(editor)
        runBlocking { marks.read(session, editor.revision) }
        assertEquals(listOf(3, text.indexOf("\"wrnog") + 1), marks.words.map { it.range.first }, "the comment's and the string's, not the names")
    }

    @Test
    fun aHugeTextIsReadAroundWhatIsInSightWhereverThatIs() {
        // 20,000 lines, a misspelling on each 1,000th: only those near the lines in sight are read, at their own offsets.
        val text = (0 until 20_000).joinToString("\n") { if (it % 1000 == 0) "// teh $it" else "val x$it = 1" }
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        for (line in 0 until editor.buffer.lineCount) editor.highlighter.tokens(line, budgetNanos = Long.MAX_VALUE / 2)
        val marks = SpellMarks(editor)
        editor.shown(15_000, 15_050)
        runBlocking { marks.read(session, editor.revision) }
        val lines = marks.marks().map { it.start.line }
        assertEquals((13..17).map { it * 1000 }, lines, "the lines ${SpellMarks.AROUND} either side of those in sight")
        assertEquals(Place(15_000, 3), marks.marks()[2].start)
    }

    @Test
    fun aFenceOpenedAboveWhatIsReadStaysCode() {
        val text = "intro\n```\n" + (0 until 5_000).joinToString("\n") { "teh code $it" } + "\n```\nwrnog prose\n"
        val editor = CodeEditor(text, MarkdownLanguage)
        val marks = SpellMarks(editor)
        editor.shown(4_900, 4_950)
        runBlocking { marks.read(session, editor.revision) }
        assertEquals(listOf("wrnog"), marks.words.map { it.text }, "the fenced lines are code even where the fence opened before the lines read")
    }
}
