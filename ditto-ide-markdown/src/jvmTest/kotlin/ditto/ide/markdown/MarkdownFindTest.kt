package ditto.ide.markdown

import ditto.ide.CodeDocument
import ditto.ide.code.CodeScene
import ditto.ide.code.FindQuery
import ditto.ide.code.onUi
import java.awt.event.KeyEvent.ALT_DOWN_MASK
import java.awt.event.KeyEvent.CTRL_DOWN_MASK
import java.awt.event.KeyEvent.META_DOWN_MASK
import java.awt.event.KeyEvent.SHIFT_DOWN_MASK
import java.awt.event.KeyEvent.VK_A
import java.awt.event.KeyEvent.VK_ENTER
import java.awt.event.KeyEvent.VK_ESCAPE
import java.awt.event.KeyEvent.VK_F
import java.awt.event.KeyEvent.VK_R
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ctrl+F in Markdown's live view: the words as they show are found, wherever they stand, and stepped through. */
class MarkdownFindTest {
    // The default keys are Cmd's on macOS.
    private val command = if (ditto.ide.Disk.mac) META_DOWN_MASK else CTRL_DOWN_MASK
    private val filler = (1..60).joinToString("") { "Line $it of filler.\n\n" }
    private val text = "# Pins\n\n" +
        "A **pine** needle here.\n\n" +
        filler +
        "| Tree | Leaf |\n| --- | --- |\n| fir | needle |\n\n" +
        "```kotlin\nval needle = 1\n```\n\n" +
        "<details>\n<summary>More</summary>\n\nA hidden needle.\n\n</details>\n\n" +
        "A **nee**dle cut in two.\n"

    private fun source(match: Int) = Regex("needle|nee\\*\\*dle").findAll(text).toList()[match].range

    private fun CodeScene.selected(document: CodeDocument): IntRange {
        val editor = document.editor
        return editor.buffer.offsetOf(editor.primary.start) until editor.buffer.offsetOf(editor.primary.end)
    }

    private fun CodeScene.find(document: CodeDocument, words: String) {
        key(VK_F, command)
        frames(5)
        type(words)
        awaitSelected(document, words)
    }

    /**
     * Waits for the search of the whole of [words]: each letter typed searches, off the interface's thread, and a part of
     * the word can be found and selected before the word is.
     */
    private fun CodeScene.awaitSelected(document: CodeDocument, words: String) {
        renderUntil("$words selected", limitSeconds = 10) { document.editor.found != null && document.editor.selected(document.editor.primary).replace("*", "") == words }
        frames(8)
    }

    /** Whether the selected match is drawn inside the view. */
    private fun CodeScene.inSight(document: CodeDocument, height: Int) {
        val state = document.editor.rows as LiveState
        val box = state.caretRect(document.editor.primary.caret)
        assertTrue(box.top >= 0f && box.bottom <= height, "at $box")
    }

    private fun CodeScene.keep(name: String) = CodeScene.captures?.let { save(render(), it.resolve("$name.png")) }

    @Test
    fun ctrlFFindsTheWordsAsTheyShowAndStepsThroughThem() = markdownInProgram(text, height = 500) { scene, document, _ ->
        scene.find(document, "needle")
        // The one in bold marks' line, the table's, the code's, the closed section's and the one with a mark inside it.
        assertEquals(5, document.editor.found!!.starts.size)
        for (match in 0..4) {
            assertEquals(source(match), scene.selected(document), "match $match")
            scene.inSight(document, 470)
            scene.keep("markdown-find-$match")
            scene.key(VK_ENTER)
            scene.frames(12)
        }
        assertEquals(source(0), scene.selected(document), "round to the first")
        scene.key(VK_ENTER, SHIFT_DOWN_MASK)
        scene.frames(12)
        assertEquals(source(4), scene.selected(document))
        // The first Escape empties the search field, the next closes Find.
        scene.key(VK_ESCAPE)
        scene.frames(5)
        scene.key(VK_ESCAPE)
        scene.frames(5)
        assertNull(document.editor.found)
        // The text has the keys again.
        scene.type("x")
        assertTrue("x" in document.editor.text && document.editor.text != text)
    }

    @Test
    fun wordsRunOverMarkup() = markdownInProgram(text) { scene, document, _ ->
        scene.find(document, "pine needle")
        assertEquals(1, document.editor.found!!.starts.size)
        assertEquals(text.indexOf("pine") until text.indexOf("needle") + 6, scene.selected(document))
    }

    @Test
    fun replaceAllLeavesAMatchWithMarkupInIt() = markdownInProgram(text) { scene, document, _ ->
        scene.key(VK_R, command)
        scene.frames(5)
        scene.type("needle")
        scene.awaitSelected(document, "needle")
        // The replace field, under the count.
        scene.click(650f, 142f)
        scene.type("cone")
        scene.key(VK_A, ALT_DOWN_MASK)
        scene.frames(8)
        assertEquals(text.replace("needle", "cone"), document.editor.text)
        assertTrue("**nee**dle" in document.editor.text)
    }

    @Test
    fun aMatchOnAnotherPageOfATableOrOffItsSideIsBroughtIntoView() {
        val columns = 14
        val long = "| " + (1..columns).joinToString(" | ") { "Column $it" } + " |\n" + "| --- ".repeat(columns) + "|\n" +
            (1..80).joinToString("") { row -> "| " + (1..columns).joinToString(" | ") { if (row == 70 && it == columns) "needle" else "value $row.$it" } + " |\n" }
        markdownInProgram(long, height = 500) { scene, document, _ ->
            scene.find(document, "needle")
            scene.frames(20)
            scene.keep("markdown-find-wide-paged")
            val box = (document.editor.rows as LiveState).caretRect(document.editor.primary.caret)
            assertTrue(box.top >= 0f && box.bottom <= 470f && box.left >= 0f && box.right <= 900f, "at $box")
        }
    }

    @Test
    fun aRowOnAnotherPageIsShownWhereItsTableStillStoodAsSource() {
        val long = "| Id | Word |\n| --- | --- |\n" + (1..80).joinToString("") { "| n$it | w$it |\n" }
        markdownInProgram(long, height = 500) { scene, document, _ ->
            // The caret at the text's start, outside every cell, shows the table as its source until it moves into one.
            val editor = document.editor
            onUi {
                editor.selectOne(editor.buffer.placeOf(long.indexOf("w70")))
                editor.reveal()
            }
            scene.frames(20)
            val box = (editor.rows as LiveState).caretRect(editor.primary.caret)
            assertTrue(box.top >= 0f && box.bottom <= 470f, "at $box")
        }
    }

    @Test
    fun theWordsShownAreTheTextsWithoutItsMarkup() {
        val shown = ShownText("# A `b c` &amp; [d](http://e) :smile:\n\n> - f\n>   g\n\n    h\n    i\n\n<table><tr><td>j k\n\n</td></tr></table>\n\nl[^1]\n\n[^1]: m\n").text
        assertEquals("A b c & d 😄\nf g\nh\ni\nj k\nl\nm", shown)
        val found = LiveFind().search("a **b**c\n", FindQuery("bc"))
        assertEquals(4, found.found.starts.single())
        assertNull(found.put(0, "x"))
    }

    @Test
    fun openOnLargeMarkdownExtractsShownSelectionWithoutFullDocumentJoin() {
        val big = "filler paragraph line\n".repeat(15_000) + "See **pine** needle here.\n"
        val editor = ditto.ide.code.CodeEditor(big, MarkdownLanguage)
        val state = ditto.ide.FindState(editor)
        state.shown = LiveFind()
        val lineIndex = editor.buffer.lineCount - 2
        val line = editor.buffer.line(lineIndex)
        val startCol = line.indexOf("**pine**")
        val endCol = startCol + "**pine** needle".length
        editor.selectOne(ditto.ide.code.Place(lineIndex, startCol), ditto.ide.code.Place(lineIndex, endCol))
        state.open(replace = false)
        assertEquals("pine needle", state.query.text)
    }
}
