package ditto.ide.code

import ditto.ide.code.kotlin.KotlinFolding
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Rows of their own above lines (a declaration's "N usages"): where lines stand, what each row holds, how carets go over them. */
class BlockRowsTest {
    private val text = """
        |fun first() {
        |    val x = 1
        |}
        |
        |fun second() {
        |    val y = 2
        |}
        |""".trimMargin()

    private fun rows(buffer: TextBuffer, vararg lines: Int, base: Rows = LineRows(buffer)) = BlockRows(buffer, base).also { it.lines = lines }

    @Test
    fun aLineWithABlockRowStandsOneRowLower() {
        val buffer = TextBuffer(text)
        val rows = rows(buffer, 0, 4)
        assertEquals(buffer.lineCount + 2, rows.total)
        assertEquals(listOf(1, 2, 3, 4, 6, 7, 8, 9), (0 until buffer.lineCount).map(rows::rowOf))
        // Each row's line: a block row is its line's, above it.
        assertEquals(listOf(0, 0, 1, 2, 3, 4, 4, 5, 6, 7), (0 until rows.total).map(rows::lineAt))
        assertEquals(listOf(1, 0, 0, 0, 1, 0, 0, 0), (0 until buffer.lineCount).map(rows::above))
    }

    @Test
    fun caretsStepOverBlockRows() {
        val buffer = TextBuffer(text)
        val rows = rows(buffer, 0, 4)
        // Down from the line above a block row goes to the line below it, and up comes back.
        assertEquals(Place(4, 2), rows.step(buffer, Place(3, 0), 1, 2))
        assertEquals(Place(3, 0), rows.step(buffer, Place(4, 2), -1, 2))
        // Up from the first line, under its block row, goes to the text's start.
        assertEquals(Place.START, rows.step(buffer, Place(0, 3), -1, 3))
        // A page down goes as far as the rows that show: two lines and a block row from line 2.
        assertEquals(Place(4, 0), rows.step(buffer, Place(2, 0), 3, 0))
    }

    @Test
    fun theRowsFollowTheBlocksAndTheText() {
        val buffer = TextBuffer(text)
        val rows = rows(buffer, 4)
        assertEquals(5, rows.rowOf(4))
        rows.lines = intArrayOf(0, 4)
        assertEquals(6, rows.rowOf(4))
        // Lines past the text's end, as after a deletion before the next count, show none.
        buffer.replace(Place(3, 0), buffer.end, "")
        assertEquals(buffer.lineCount + 1, rows.total)
    }

    @Test
    fun aLineFoldedAwayShowsNoBlockRow() {
        val source = "fun first() {\n    val x = 1\n    val y = 2\n}\n"
        val editor = CodeEditor(source, Language.forFile("x.kt")).also { it.folds.update(KotlinFolding.regions(source)) }
        val folds = FoldRows(editor.buffer, LineRows(editor.buffer), editor.folds)
        val rows = rows(editor.buffer, 0, 2, base = folds)
        assertEquals(editor.buffer.lineCount + 2, rows.total)
        editor.folds.collapse(editor.folds.all.first { it.start.line == 0 })
        // Lines 0 to 3 are one row, under line 0's block row; line 2's is folded away with it.
        assertEquals(1, rows.rowOf(0))
        assertEquals(0, rows.above(2))
        assertEquals(folds.total + 1, rows.total)
        assertEquals(0, rows.lineAt(0))
    }

    @Test
    fun wrappedLinesKeepTheirBlockRowAboveTheirFirstRow() {
        val buffer = TextBuffer("short\n" + "word ".repeat(10) + "\nend\n")
        val wrapped = WrapRows(buffer, 20)
        val rows = rows(buffer, 1, base = wrapped)
        assertEquals(2, rows.rowOf(1))
        assertEquals(1, rows.lineAt(1))
        assertEquals(1, rows.lineAt(2 + wrapped.breaks(1).size))
        assertEquals(2, rows.lineAt(3 + wrapped.breaks(1).size))
        // Up from the wrapped line's first row goes over the block row to the line above.
        assertEquals(0, rows.step(buffer, Place(1, 0), -1, 0).line)
        wrapped.close()
    }
}
