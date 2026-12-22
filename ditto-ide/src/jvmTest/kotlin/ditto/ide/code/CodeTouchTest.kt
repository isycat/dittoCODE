package ditto.ide.code

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.dp
import ditto.ide.code.languages.KotlinLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Fingers on a code view: what a phone's do. */
class CodeTouchTest {
    private val text = (1..80).joinToString("\n") { "val name$it = other$it" }

    private fun scene(run: CodeScene.() -> Unit) = CodeScene(CodeEditor(text, KotlinLanguage), width = 400, height = 600).use(run)

    /** The middle of the character at [line], [column]. */
    private fun CodeScene.at(line: Int, column: Int): Offset {
        val caret = layout.caretRect(Place(line, column))
        return Offset(caret.left + 3f, caret.center.y)
    }

    private fun CodeScene.tap(point: Offset) {
        touch(PointerEventType.Press, point to true)
        render()
        touch(PointerEventType.Release, point to false)
        render()
    }

    /** One finger from [from] down to [to], a frame each step. */
    private fun CodeScene.swipe(from: Offset, to: Offset, steps: Int = 10) {
        touch(PointerEventType.Press, from to true)
        for (i in 1..steps) {
            render()
            touch(PointerEventType.Move, (from + (to - from) * (i / steps.toFloat())) to true)
        }
        // Held still before it is lifted: no fling.
        frames(3)
    }

    @Test
    fun aTapPlacesTheCaretAndADragScrolls() = scene {
        tap(at(4, 6))
        assertEquals(Selection(Place(4, 6)), editor.primary)
        val from = Offset(200f, 400f)
        swipe(from, Offset(200f, 300f))
        assertEquals(100f, editor.scrollY, 1f)
        assertEquals(Selection(Place(4, 6)), editor.primary, "a drag selects nothing")
    }

    @Test
    fun aLongPressSelectsAWordAndDraggingItExtendsByWords() = scene {
        val start = at(4, 6)
        touch(PointerEventType.Press, start to true)
        frames(40)
        assertEquals(Selection(Place(4, 4), Place(4, 9)), editor.primary)
        touch(PointerEventType.Move, at(4, 13) to true)
        render()
        assertEquals(Selection(Place(4, 4), Place(4, 18)), editor.primary)
        touch(PointerEventType.Release, at(4, 13) to false)
    }

    /** Lifted while it moves, the text goes on as fast and slows; lifted after a rest, it stays. */
    @Test
    fun aFlingGoesOnAsFastAsTheFingerMoved() = scene {
        val from = Offset(200f, 500f)
        fun flung(rest: Int): Float {
            editor.scrollY = 0f
            touch(PointerEventType.Press, from to true)
            for (i in 1..10) {
                render()
                touch(PointerEventType.Move, from - Offset(0f, i * 10f) to true)
            }
            frames(rest)
            val held = editor.scrollY
            touch(PointerEventType.Release, from - Offset(0f, 100f) to false)
            frames(120)
            return editor.scrollY - held
        }
        // 600 pixels a second, slowed by friction to 30: (600 - 30) / 5 on.
        assertEquals(114f, flung(rest = 1), 15f)
        assertEquals(0f, flung(rest = 10))
    }

    /** A second finger (a pinch, a palm) neither moves the text by the fingers' distance nor starts anything of its own. */
    @Test
    fun aSecondFingerChangesNothing() = scene {
        val (first, second) = Offset(200f, 300f) to Offset(250f, 500f)
        swipe(first, Offset(200f, 260f))
        val scrolled = editor.scrollY
        val held = Offset(200f, 260f)
        touch(PointerEventType.Press, held to true, second to true)
        repeat(5) {
            render()
            touch(PointerEventType.Move, held to true, second + Offset(0f, it * 8f) to true)
        }
        assertEquals(scrolled, editor.scrollY, "the second finger scrolls")
        touch(PointerEventType.Release, held to true, second to false)
        render()
        touch(PointerEventType.Move, held - Offset(0f, 20f) to true)
        render()
        assertEquals(scrolled + 20f, editor.scrollY, 1f, "the first goes on scrolling")
    }

    /** The on-screen keyboard opens over the view's lower part, where the caret was tapped. */
    @Test
    fun theCaretStaysInSightAsTheKeyboardOpens() {
        val editor = CodeEditor(text, KotlinLanguage)
        var height by mutableStateOf(600)
        lateinit var layout: CodeLayoutInfo
        CodeScene(editor, width = 400, height = 600, content = { focus ->
            CodeView(editor, Themes.DITTO_DARK, Modifier.fillMaxWidth().height(height.dp), focusRequester = focus) { layout = it }
        }).use { scene ->
            fun tapped(line: Int) {
                val caret = layout.caretRect(Place(line, 6))
                scene.tap(Offset(caret.left + 1f, caret.center.y))
                assertEquals(line, editor.primary.caret.line)
            }
            tapped(20)
            height = 250
            scene.frames(3)
            val caret = layout.caretRect(editor.primary.caret)
            assertTrue(editor.scrollY > 0f && caret.top >= 0f && caret.bottom <= 250f, "the caret is at $caret of 250")

            // Tapped in what stays in sight, nothing moves.
            height = 600
            scene.frames(3)
            tapped(editor.primary.caret.line - 5)
            val before = editor.scrollY
            height = 400
            scene.frames(3)
            assertEquals(before, editor.scrollY)
        }
    }
}
