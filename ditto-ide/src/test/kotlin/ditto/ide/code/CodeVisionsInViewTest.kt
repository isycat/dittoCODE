package ditto.ide.code

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "N usages" above declarations in a drawn code view (IDE-08): each on a row of its own above its line, which moves
 * the text below it down a row; a click on it is told, a click beside it puts the caret on the line below, and the
 * line at the view's top stays there as the rows come.
 */
class CodeVisionsInViewTest {
    private val source = "class Bag {\n    fun count(): Int = 0\n\n    fun copy(): Bag = Bag()\n}\n"

    private fun visions(editor: CodeEditor) = listOf(
        CodeVision(Place(0, 0), "3 usages", Place(0, 6)),
        CodeVision(Place(1, 4), "1 usage", Place(1, 8)),
        CodeVision(Place(3, 4), "no usages", Place(3, 8)),
    ).also { check(editor.buffer.line(3).startsWith("    fun copy")) }

    @Test fun eachVisionStandsOnARowAboveItsLineAndAClickOnItIsTold() {
        val holder = arrayOfNulls<CodeLayoutInfo>(1)
        val editor = CodeEditor(source, Language.forFile("x.kt"))
        var shown by mutableStateOf(Anchored.none<CodeVision>())
        val clicked = ArrayList<CodeVision>()
        CodeScene(editor, Themes.MOONSHINE_DARK, width = 600, height = 200, content = { focus ->
            CodeView(editor, Themes.MOONSHINE_DARK, visions = shown, onVision = { clicked += it }, focusRequester = focus) { holder[0] = it }
        }).use { scene ->
            scene.render()
            val layout = holder[0]!!
            val before = (0 until editor.buffer.lineCount).map { layout.caretRect(Place(it, 0)).top }
            shown = anchoredVisions(visions(editor))
            scene.render()
            val image = scene.render()
            CodeScene.captures?.let { scene.save(image, it.resolve("usage-counts.png")) }
            val lh = before[1] - before[0]
            val after = (0 until editor.buffer.lineCount).map { layout.caretRect(Place(it, 0)).top }
            // At the top the view stays there: line 0 a row lower, lines 1 and 2 two, line 3 and on three rows lower.
            assertEquals(listOf(1, 2, 2, 3, 3, 3), before.indices.map { Math.round((after[it] - before[it]) / lh) })
            // A click on "1 usage", on the row above line 1, from the declaration's column across.
            val row = after[1] - lh + lh / 2
            val x = layout.caretRect(Place(1, 4)).left + 4f
            scene.click(x, row)
            scene.render()
            assertEquals(listOf(Place(1, 8)), clicked.map { it.target })
            // Beside it, on the same row, the caret goes to the line below.
            scene.click(layout.caretRect(Place(1, 18)).left + 300f, row)
            scene.render()
            assertEquals(1, clicked.size)
            assertEquals(1, editor.primary.caret.line)
            // Down from line 2 goes over line 3's vision row to line 3.
            editor.selectOne(Place(2, 0))
            scene.key(java.awt.event.KeyEvent.VK_DOWN)
            scene.render()
            assertEquals(3, editor.primary.caret.line)
        }
    }

    @Test fun theLineAtTheTopStaysThereAsVisionsCome() {
        val text = (0 until 80).joinToString("\n") { "fun f$it() = $it" } + "\n"
        val holder = arrayOfNulls<CodeLayoutInfo>(1)
        val editor = CodeEditor(text, Language.forFile("x.kt"))
        var shown by mutableStateOf(Anchored.none<CodeVision>())
        CodeScene(editor, Themes.MOONSHINE_DARK, width = 600, height = 200, content = { focus ->
            CodeView(editor, Themes.MOONSHINE_DARK, visions = shown, focusRequester = focus) { holder[0] = it }
        }).use { scene ->
            scene.render()
            val layout = holder[0]!!
            editor.scrollY = layout.caretRect(Place(40, 0)).top + editor.scrollY
            scene.render()
            val top = layout.caretRect(Place(40, 0)).top
            shown = anchoredVisions((0 until 80).map { CodeVision(Place(it, 0), "1 usage", Place(it, 4)) })
            scene.render()
            assertEquals(top, layout.caretRect(Place(40, 0)).top, 0.5f)
            assertTrue(editor.scrollY > 0f)
        }
    }
}
