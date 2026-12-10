package ditto.ide.table

import androidx.compose.ui.ExperimentalComposeUiApi
import ditto.ide.code.CodeEditor
import ditto.ide.code.Language
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** An input method typing into the table: composed text shows in the caret's cell, committed text starts typing into it. */
@OptIn(ExperimentalComposeUiApi::class)
class TableInputTest {
    private fun table() = TableState(CodeEditor("a,b\n1,2\n", Language.PLAIN), "t.csv")

    @Test
    fun composedTextShowsInTheCellAndCommittedTextTypesOverIt() {
        val state = table()
        state.select(Cell(0, 1))
        val input = TableInputRequest(state) { null }
        input.editText { setComposingText("に", 1) }
        assertEquals("に", state.composing)
        assertNull(state.editing)
        input.editText { setComposingText("にほん", 1) }
        assertEquals("にほん", state.composing)
        input.editText { commitText("日本", 1) }
        assertEquals("", state.composing)
        assertEquals(Cell(0, 1), state.editing)
        assertEquals("日本", state.editText)
        assertEquals("", input.state.toString())
    }

    @Test
    fun aCompositionCancelledLeavesTheCellAsItWas() {
        val state = table()
        val input = TableInputRequest(state) { null }
        input.editText { setComposingText("ㅎ", 1) }
        input.editText { setComposingText("", 1) }
        assertEquals("", state.composing)
        assertNull(state.editing)
        assertEquals("1", state.valueAt(Cell(0, 0)))
    }

    @Test
    fun theOlderEditCommandsAreReadTheSameWay() {
        val state = table()
        val input = TableInputRequest(state) { null }
        input.onEditCommand(listOf(androidx.compose.ui.text.input.SetComposingTextCommand("é", 1)))
        assertEquals("é", state.composing)
        input.onEditCommand(listOf(androidx.compose.ui.text.input.FinishComposingTextCommand()))
        assertEquals("é", state.editText)
    }
}
