package ditto.ide.markdown

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import ditto.commonmark.ext.gfm.tables.TableBlock
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.CodeTheme
import ditto.ide.code.VsCodeThemes
import java.awt.event.KeyEvent.CTRL_DOWN_MASK
import java.awt.event.KeyEvent.SHIFT_DOWN_MASK
import java.awt.event.KeyEvent.VK_DOWN
import java.awt.event.KeyEvent.VK_ENTER
import java.awt.event.KeyEvent.VK_HOME
import java.awt.event.KeyEvent.VK_LEFT
import java.awt.event.KeyEvent.VK_RIGHT
import java.awt.event.KeyEvent.VK_TAB
import java.awt.event.KeyEvent.VK_UP
import java.awt.event.KeyEvent.VK_Z
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** A table of the live view sorted by its header and turned a page at a time (CODE-23): what shows changes, the text never does. */
class MarkdownTableSortTest {
    private val theme: CodeTheme by lazy { VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null) }

    private inner class Live(val editor: CodeEditor, val scene: CodeScene) {
        val state get() = editor.rows as LiveState
        fun key(code: Int, modifiers: Int = 0) = scene.key(code, modifiers).also { scene.frames(4) }
        fun rect(word: String) = state.caretRect(editor.buffer.placeOf(editor.text.indexOf(word)))
        fun shows(word: String) = rect(word).top > -1e5f

        /** Which of [words] show, from the top down. */
        fun order(vararg words: String) = words.filter(::shows).sortedWith(compareBy({ rect(it).top }, { rect(it).left })).joinToString(" ")

        /** Clicks the arrow at the right of the column named [name]. */
        fun sort(name: String, shift: Boolean = false) {
            val at = rect(name)
            var x = at.left
            do scene.move(x++, at.center.y) while (!state.tables.onArrow)
            scene.drag(Offset(x + 3, at.center.y), shift = shift)
            scene.move(1f, 1f)
            scene.frames(3)
        }

        fun click(word: String) = rect(word).let { scene.click(it.left, it.center.y) }.also { scene.frames(3) }

        /** Clicks under the row with [word], [x] pixels in from the table's left. */
        fun clickUnder(word: String, x: Float) = rect(word).let { scene.click(rect("Id").left.coerceAtMost(it.left) - 14 + x, it.bottom + 7 + 16) }.also { scene.frames(4) }
        fun caretIn(word: String) = editor.buffer.offsetOf(editor.primary.caret).let { at -> assertTrue(at in editor.text.indexOf(word)..editor.text.indexOf(word) + word.length, "caret in $word, at ${editor.text.substring(at).take(12)}") }
        fun save(name: String) = CodeScene.captures?.let { scene.save(scene.render(), it.resolve(name)) }
    }

    private fun live(text: String, height: Int = 500, use: Live.() -> Unit) {
        val editor = CodeEditor(text, MarkdownLanguage)
        CodeScene(editor, theme, 700, height, content = { focus -> MarkdownLive(editor, theme, Modifier, focusRequester = focus) }).use { scene ->
            scene.frames(3)
            Live(editor, scene).use()
        }
    }

    private val few = "Above\n\n| Name | Size | Kind |\n| --- | --- | --- |\n| pear | 10 | fruit |\n| **apple** | 9 | fruit |\n| leek |  | green |\n| fig | 100 | fruit |\n\nBelow\n"
    private val many = "Above\n\n| Id | Word |\n| --- | --- |\n" + (1..120).joinToString("") { "| n${it}n | w${it}w |\n" } + "\nBelow\n"

    @Test
    fun aHeadersArrowSortsUpDownThenAsWrittenAndTheTextStays() = live(few) {
        assertEquals("pear apple leek fig", order("pear", "apple", "leek", "fig"))
        sort("Size")
        // As numbers, the empty one last.
        assertEquals("apple pear fig leek", order("pear", "apple", "leek", "fig"))
        save("markdown-table-sorted.png")
        sort("Size")
        assertEquals("fig pear apple leek", order("pear", "apple", "leek", "fig"))
        sort("Size")
        assertEquals("pear apple leek fig", order("pear", "apple", "leek", "fig"))
        sort("Kind")
        sort("Name", shift = true)
        assertEquals("apple fig pear leek", order("pear", "apple", "leek", "fig"))
        save("markdown-table-sorted-by-two.png")
        assertEquals(few, editor.text)
        key(VK_Z, CTRL_DOWN_MASK)
        assertEquals(few, editor.text)
    }

    @Test
    fun aSortedTableIsEditedAndWalkedAsItShows() = live(few.replace("**", "")) {
        sort("Size")
        // Shown: apple 9, pear 10, fig 100, leek.
        click("apple")
        key(VK_DOWN); caretIn("pear")
        key(VK_DOWN); caretIn("fig")
        key(VK_UP); caretIn("pear")
        key(VK_HOME); key(VK_LEFT)
        assertEquals("| apple | 9 | fruit", editor.primary.caret.let { editor.buffer.line(it.line).take(it.column) })
        key(VK_RIGHT); caretIn("pear")
        // What is typed goes to the row it is typed in, which stays where it is; Tab and Enter go to the next row shown.
        key(VK_HOME)
        scene.type("x"); scene.frames(3)
        assertTrue("| xpear | 10 " in editor.text)
        assertEquals("apple pear fig leek", order("pear", "apple", "leek", "fig"))
        key(VK_ENTER); caretIn("fig")
        key(VK_TAB); key(VK_TAB); key(VK_TAB); caretIn("leek")
        key(VK_TAB, SHIFT_DOWN_MASK); key(VK_TAB, SHIFT_DOWN_MASK); key(VK_TAB, SHIFT_DOWN_MASK); caretIn("fig")
        assertEquals("apple pear fig leek", order("pear", "apple", "leek", "fig"))
        // Under the last row shown Enter makes a row, the file's last and the table's.
        click("leek"); key(VK_ENTER)
        scene.type("new"); scene.frames(3)
        assertTrue(Regex("""\| fig +\| 100 +\| fruit \|\n\| new """).containsMatchIn(editor.text), editor.text)
        assertEquals("apple pear fig leek new", order("pear", "apple", "leek", "fig", "new"))
    }

    @Test
    fun aSortFollowsItsTableAsTextAboveItChanges() = live(few) {
        sort("Size")
        click("Above"); key(VK_HOME)
        scene.type("Some "); scene.frames(3)
        key(VK_ENTER); scene.frames(3)
        assertEquals("apple pear fig leek", order("pear", "apple", "leek", "fig"))
        // Another click goes on from there.
        sort("Size")
        assertEquals("fig pear apple leek", order("pear", "apple", "leek", "fig"))
    }

    @Test
    fun aLongTableShowsAPageAtATime() = live(many, height = 1400) {
        assertTrue(shows("n1n") && shows("n25n") && !shows("n26n") && shows("Below"))
        save("markdown-table-pages.png")
        clickUnder("n25n", 36f)
        assertTrue(!shows("n25n") && shows("n26n") && shows("n50n") && !shows("n51n"))
        clickUnder("n50n", 12f)
        assertTrue(shows("n25n") && !shows("n26n"))
        // The caret past the page's last row goes on to the next page, and back.
        click("n25n")
        key(VK_DOWN); caretIn("n26n"); assertTrue(shows("n26n") && !shows("n25n"))
        key(VK_UP); caretIn("n25n"); assertTrue(shows("n25n") && !shows("n26n"))
        // A place put in sight from elsewhere (a match found, a definition gone to) brings its page.
        editor.selectOne(editor.buffer.placeOf(many.indexOf("n77n")))
        editor.reveal()
        scene.frames(6)
        assertTrue(shows("n77n") && !shows("n75n"))
        sort("Id"); sort("Id")
        assertTrue(shows("n120n") && shows("n96n") && !shows("n95n"))
        assertEquals(many, editor.text)
    }

    @Test
    fun theHeadersArrowsShowUnderThePointerAlone() = live(few) {
        fun pixels() = scene.render().let { image -> org.jetbrains.skia.Bitmap().also { it.allocPixels(image.imageInfo); image.readPixels(it) }.readPixels()!!.toList() }
        click("Below")
        state.away = true
        scene.move(1f, 1f); scene.frames(3)
        val before = pixels()
        // A table nobody sorted has nothing made for it.
        assertEquals(null, state.entries.firstNotNullOf { entry -> (entry.node as? TableBlock)?.let { state.tables.of(it, entry) to true } }.first)
        rect("Size").let { scene.move(it.left, it.center.y) }
        assertNotEquals(before, pixels())
        scene.move(1f, 1f)
        assertEquals(before, pixels())
    }
}
