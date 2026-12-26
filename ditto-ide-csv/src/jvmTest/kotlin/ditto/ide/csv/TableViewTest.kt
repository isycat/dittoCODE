package ditto.ide.csv

import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.Themes
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent.CTRL_DOWN_MASK
import java.awt.event.KeyEvent.SHIFT_DOWN_MASK
import java.awt.event.KeyEvent.VK_DOWN
import java.awt.event.KeyEvent.VK_END
import java.awt.event.KeyEvent.VK_ENTER
import java.awt.event.KeyEvent.VK_ESCAPE
import java.awt.event.KeyEvent.VK_F2
import java.awt.event.KeyEvent.VK_RIGHT
import java.awt.event.KeyEvent.VK_TAB
import java.awt.event.KeyEvent.VK_Z
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The table as it is drawn and worked with the keys and the pointer, off the screen. */
class TableViewTest {
    private fun scene(text: String, name: String = "t.csv"): Pair<TableState, CodeScene> {
        val editor = CodeEditor(text, Language.PLAIN)
        val state = TableState(editor, name)
        return state to CodeScene(editor, width = 900, height = 400) { focus -> TableView(state, Themes.DITTO_DARK, focusRequester = focus) }
    }

    @Test
    fun drawsTheCellsAndHeader() {
        val (state, scene) = scene("name,age\nAnn,31\nBo,7\n")
        scene.use {
            val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(it.render())
            val background = bitmap.getColor(890, 390)
            val inked = (0 until 120 step 2).sumOf { y -> (0 until 400 step 2).count { x -> bitmap.getColor(x, y) != background } }
            assertTrue(inked > 300, "the header, numbers and cells draw: $inked points inked")
            assertEquals(2, state.rowCount)
        }
    }

    /** Ctrl+F is the table's own; with Shift it is Find in files, which the window opens. */
    @Test
    fun findInFilesIsNotTheTablesFind() {
        val (state, scene) = scene("a,b\n1,2\n")
        scene.use {
            it.key(java.awt.event.KeyEvent.VK_F, CTRL_DOWN_MASK or SHIFT_DOWN_MASK)
            assertFalse(state.findShown)
            it.key(java.awt.event.KeyEvent.VK_F, CTRL_DOWN_MASK)
            assertTrue(state.findShown)
        }
    }

    @Test
    fun keysMoveTypeIntoACellAndUndo() {
        val (state, scene) = scene("a,b\n1,2\n3,4\n")
        scene.use {
            it.key(VK_RIGHT)
            it.key(VK_DOWN)
            assertEquals(Cell(1, 1), state.caret)
            // A character typed replaces the cell's value; Enter keeps it and goes down.
            it.type("9")
            it.frames(3)
            assertEquals(Cell(1, 1), state.editing)
            assertEquals("9", state.editText)
            it.type("5")
            it.frames(1)
            assertEquals("95", state.editText)
            it.key(VK_ENTER)
            it.frames(3)
            assertEquals("a,b\n1,2\n3,95\n", state.editor.text)
            // F2 edits what is there; Tab keeps it and goes right; Esc puts a cell back.
            it.key(java.awt.event.KeyEvent.VK_UP)
            it.key(VK_F2)
            it.frames(3)
            it.type("x")
            it.key(VK_TAB)
            it.frames(3)
            assertEquals("a,b\n1,2x\n3,95\n", state.editor.text)
            it.key(VK_F2)
            it.frames(3)
            it.type("gone")
            it.key(VK_ESCAPE)
            it.frames(3)
            assertEquals("a,b\n1,2x\n3,95\n", state.editor.text)
            it.key(VK_Z, CTRL_DOWN_MASK)
            it.frames(3)
            assertEquals("a,b\n1,2\n3,95\n", state.editor.text)
            it.key(VK_END, CTRL_DOWN_MASK or SHIFT_DOWN_MASK)
            assertEquals(Cell(1, 1), state.caret)
        }
    }

    @Test
    fun aClickOnTheArrowBesideAColumnsNameSortsByItAndRowsKeepTheirNumbers() {
        val (state, scene) = scene("n\n3\n1\n2\n")
        scene.use {
            it.frames(3)
            // Before the name of a column of numbers, which stands at its right.
            it.click(111f, 24f)
            it.renderUntil("rows sorted") { state.rows != null && !state.working }
            assertEquals(listOf(2, 3, 1), state.rows!!.order.toList())
            it.click(111f, 24f)
            it.renderUntil("rows sorted down") { state.sort.singleOrNull()?.descending == true && !state.working }
            assertEquals(listOf(1, 3, 2), state.rows!!.order.toList())
            it.click(111f, 24f)
            it.renderUntil("rows as written") { state.rows == null }
        }
    }

    @Test
    fun aMillionRowsDrawOnlyWhatShows() {
        val text = buildString { append("id,v\n"); for (i in 0 until 1_000_000) append(i).append(',').append(i % 97).append('\n') }
        val (state, scene) = scene(text)
        scene.use {
            it.frames(3)
            state.select(Cell(state.rowCount - 1, 1))
            val at = System.nanoTime()
            it.frames(3)
            val took = (System.nanoTime() - at) / 1e6
            assertEquals(999_999, state.recordOf(state.caret.row) - 1)
            println("A million rows: the frame after jumping to the end took $took ms")
        }
    }

    @Test
    fun aFilteredColumnSaysWhatFiltersItUnderItsNameWhichOpensItsValueList() {
        val (state, scene) = scene("city,n\nOslo,1\nOsaka,2\nOslo,3\n")
        scene.use {
            it.frames(3)
            val plain = org.jetbrains.skia.Bitmap.makeFromImage(it.render())
            state.filterValues(0, ValueFilter.only("Oslo"))
            it.renderUntil("rows filtered") { state.rows?.order?.toList() == listOf(1, 3) && !state.working }
            val filtered = org.jetbrains.skia.Bitmap.makeFromImage(it.render())
            // What filters it: points in the header in the accent, where none were before.
            fun blue(colour: Int) = (colour and 0xFF) > 180 && (colour and 0xFF) > ((colour shr 16) and 0xFF) + 40
            val header = 48
            assertTrue((0 until header).none { y -> (0 until 300).any { x -> blue(plain.getColor(x, y)) } })
            val changed = (0 until header).flatMap { y -> (0 until 300).filter { x -> blue(filtered.getColor(x, y)) }.map { x -> x to y } }
            assertTrue(changed.size > 10, "what filters it draws: ${changed.size} points changed")
            CodeScene.captures?.let { dir -> it.save(it.render(), dir.resolve("table-funnel.png")) }
            val x = changed.map { p -> p.first }.average().toFloat()
            val y = changed.map { p -> p.second }.average().toFloat()
            it.click(x, y)
            it.frames(5)
            CodeScene.captures?.let { dir -> it.save(it.render(), dir.resolve("table-value-list.png")) }
            val listed = org.jetbrains.skia.Bitmap.makeFromImage(it.render())
            val below = (60 until 200 step 2).sumOf { py -> (0 until 400 step 2).count { px -> listed.getColor(px, py) != filtered.getColor(px, py) } }
            assertTrue(below > 500, "the value list shows under the name: $below points changed")
            // Escape closes it; the right-click's menu on a cell opens.
            it.key(VK_ESCAPE)
            it.frames(3)
            it.rightClick(x, 64f)
            it.frames(5)
            CodeScene.captures?.let { dir -> it.save(it.render(), dir.resolve("table-cell-menu.png")) }
        }
    }
}
