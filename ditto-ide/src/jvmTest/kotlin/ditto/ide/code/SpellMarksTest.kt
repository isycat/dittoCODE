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

    @Test
    fun repeatedReadOnUnchangedWindowSkipsRecheckingAndUnlexedCodeDoesNotForceLexing() {
        var calls = 0
        val counting = SpellSession(object : SpellChecker {
            override val name = "counting"
            override fun misspelled(word: String): Boolean {
                calls++
                return word.lowercase() in wrong
            }
            override fun suggestions(word: String, limit: Int) = listOf("the")
            override fun addToDictionary(word: String) {}
        })
        val editor = CodeEditor("teh cat\n" + (1..600).joinToString("\n") { "line $it" }, MarkdownLanguage)
        val marks = SpellMarks(editor)
        editor.shown(0, 40)
        runBlocking { marks.read(counting, editor.revision) }
        val firstCalls = calls
        assertTrue(firstCalls > 0)
        // Scrolling 300 lines inside a 601-line file keeps the exact same 0..600 window: no re-check.
        editor.shown(300, 340)
        runBlocking { marks.read(counting, editor.revision) }
        assertEquals(firstCalls, calls, "unchanged checked window should not re-run spell checker")

        // Unlexed code file: reading spell regions must not force lexing or raise wanted lines.
        val code = CodeEditor((0 until 5_000).joinToString("\n") { "// teh $it" }, ditto.ide.code.languages.KotlinLanguage)
        val codeMarks = SpellMarks(code)
        code.shown(2_500, 2_540)
        runBlocking { codeMarks.read(session, code.revision) }
        assertEquals(0, code.highlighter.cleanLine, "spelling must not synchronously lex unread lines")
        assertTrue(code.highlighter.caughtUp, "spelling must not raise highlighter wanted beyond clean")
    }

    @Test
    fun giantMinifiedAndLongLineFilesAreCappedToMaxChars() {
        // Single giant line over MAX_CHARS is skipped cleanly without stalling.
        val giant = "teh " + "a".repeat(SpellMarks.MAX_CHARS + 1024)
        val giantEditor = CodeEditor(giant, MarkdownLanguage)
        val giantMarks = SpellMarks(giantEditor)
        runBlocking { giantMarks.read(session, giantEditor.revision) }
        assertEquals(emptyList(), giantMarks.words)

        // Many long lines exceeding MAX_CHARS check around inSight within the character budget.
        val pad = "x".repeat(2_000)
        val lines = (0 until 1_000).joinToString("\n") { i -> if (i == 500) "teh $pad" else "$pad $i" }
        val longEditor = CodeEditor(lines, MarkdownLanguage)
        val longMarks = SpellMarks(longEditor)
        longEditor.shown(495, 505)
        runBlocking { longMarks.read(session, longEditor.revision) }
        assertEquals(listOf("teh"), longMarks.words.map { it.text })
    }
}
