package ditto.ide.code

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerIcon
import ditto.ide.code.kotlin.KotlinOccurrenceMarks
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The code view's scrollbar: a tick for each line the find bar found, as VS Code's overview ruler and IntelliJ's error stripe show them. */
class ScrollLaneTest {
    private val width = 700
    private val height = 300

    private fun Image.at(x: Int, y: Int): Int = Bitmap.makeFromImage(this).use { it.getColor(x, y) }

    private fun near(expected: Int, drawn: Int): Boolean = (0..24 step 8).all { kotlin.math.abs((expected shr it and 0xFF) - (drawn shr it and 0xFF)) <= 2 }

    /**
     * The thumb as the ditto design standard has it, whatever theme colours the code: thin at rest, wider and brighter
     * under the pointer, seen on what it lies over (12-15: the 14% of the text's colour it was drawn in could not be).
     */
    @Test
    fun theThumbIsThinAtRestAndWiderAndBrighterUnderThePointer() {
        val editor = CodeEditor((0 until 400).joinToString("\n") { "val name$it = $it" }, Language.PLAIN)
        val theme = Themes.DITTO_DARK
        val palette = theme.palette
        CodeScene(editor, theme, width, height).use { scene ->
            repeat(2) { scene.render() }
            val x = width - (ScrollLane.WIDTH / 2).toInt()
            // What the thumb is drawn over: the caret's line, at the lane's edge beside the thumb.
            val background = Color(scene.render().at(width - ScrollLane.WIDTH.toInt() + 1, 8))
            fun at() = scene.render().at(x, 8)
            assertTrue(near(ScrollLane.thumbColour(palette, ScrollLane.REST).compositeOver(background).toArgb(), at()), "at rest")
            val beside = x + ScrollLane.THUMB.toInt() / 2 + 1
            assertTrue(near(background.toArgb(), scene.render().at(beside, 20)) || near(palette.background.toArgb(), scene.render().at(beside, 20)), "thin at rest")
            scene.move(x.toFloat(), 8f)
            scene.render()
            assertTrue(near(ScrollLane.thumbColour(palette, ScrollLane.HOVER).compositeOver(background).toArgb(), at()), "under the pointer")
            assertTrue(near(ScrollLane.thumbColour(palette, ScrollLane.HOVER).toArgb(), scene.render().at(beside, 20)), "wider under the pointer")
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("scrollbar-thumb-hover.png")) }
            scene.move(10f, 100f)
            scene.render()
            assertTrue(near(ScrollLane.thumbColour(palette, ScrollLane.REST).compositeOver(background).toArgb(), at()), "the pointer gone")
            // At rest it stands out from the code's background 3 to 1 at least, WCAG's least for what a control shows;
            // brighter under the pointer.
            val code = palette.background
            val rest = ScrollLane.thumbColour(palette, ScrollLane.REST).compositeOver(code)
            assertTrue(ScrollLane.contrastOf(rest, code) >= 2.95f, "seen: ${rest.toArgb().toString(16)} on ${code.toArgb().toString(16)}")
            // Over the caret's line too, whose highlight runs under the lane, as the thumb at the top of a file is drawn.
            val line = palette.caretRow.compositeOver(code)
            assertTrue(ScrollLane.contrastOf(Color(at()), line) >= 2.95f, "seen over the caret's line: ${at().toString(16)} on ${line.toArgb().toString(16)}")
            val hover = ScrollLane.thumbColour(palette, ScrollLane.HOVER).compositeOver(code)
            assertTrue(ScrollLane.contrastOf(hover, code) > ScrollLane.contrastOf(rest, code) + 0.5f, "brighter under the pointer")
        }
    }

    @Test
    fun theFindBarsMatchesShowAsTicksOnTheScrollbarAndGoWithThem() {
        val text = (0 until 200).joinToString("\n") { if (it == 50 || it == 150) "val found$it = 1" else "val name$it = 2" }
        val editor = CodeEditor(text, Language.PLAIN)
        val theme = Themes.DITTO_DARK
        CodeScene(editor, theme, width, height).use { scene ->
            repeat(2) { scene.render() }
            val x = width - (ScrollLane.WIDTH / 2).toInt()
            fun tickY(line: Int): Int = (ScrollLane.tickTop(line.toFloat() / 200f, height.toFloat(), 1f) + 1f).toInt()
            val background = scene.render().at(x, tickY(150))
            val starts = listOf(50, 150).map { editor.buffer.offsetOf(Place(it, 4)) }
            editor.showFound(FoundMatches(starts.toIntArray(), starts.map { it + 5 }.toIntArray(), 0, editor.revision))
            scene.render()
            val shown = scene.render()
            CodeScene.captures?.let { scene.save(shown, it.resolve("scrollbar-find-ticks.png")) }
            val tick = theme.palette.searchMatchStripe.compositeOver(Color(background)).toArgb()
            val drawn = shown.at(x, tickY(150))
            assertTrue(near(tick, drawn), "the match on line 151 ticked in the theme's colour")
            assertTrue(shown.at(x, tickY(100)) == background, "no tick where nothing was found")
            editor.showFound(null)
            scene.render()
            assertEquals(background, scene.render().at(x, tickY(150)), "the ticks go with the matches")
        }
    }

    /**
     * Every tick is a click to its line and column, the ticks under the thumb too (12-25: the thumb of a file not much
     * longer than the view covers most of the lane, and a press there only held it).
     */
    @Test
    fun aTickOfAnyKindGoesToItsPlaceUnderTheThumbToo() {
        val text = (0 until 40).joinToString("\n") { "val name$it = $it" }
        val editor = CodeEditor(text, Language.PLAIN)
        val problems = listOf(
            CodeMark(Place(3, 8), Place(3, 9), error = false, message = "later"),
            CodeMark(Place(3, 4), Place(3, 8), error = true, message = "first"),
        )
        CodeScene(editor, Themes.DITTO_DARK, width, height, marks = problems).use { scene ->
            repeat(2) { scene.render() }
            val view = scene.layout as CodeViewState
            val x = width - ScrollLane.WIDTH / 2
            // The document: 40 lines, the last brought to the top at the most.
            fun tick(line: Int): Float = ScrollLane.tickTop(line / 40f, height.toFloat(), 1f) + 1f
            fun caret() = editor.primary.anchor to editor.primary.caret
            fun click(y: Float) {
                scene.move(x, y)
                scene.render()
                assertEquals(PointerIcon.Hand, view.pointerIcon, "a hand at $y")
                scene.click(x, y)
                repeat(2) { scene.render() }
            }
            // The thumb, over half the lane, lies over the problem's tick: the errors' place is gone to.
            click(tick(3))
            assertEquals(Place(3, 4) to Place(3, 4), caret(), "the problem under the thumb")
            assertEquals(0f, editor.scrollY, "in sight, so not scrolled")
            // A match the find bar found, under the thumb too.
            val start = editor.buffer.offsetOf(Place(10, 4))
            editor.showFound(FoundMatches(intArrayOf(start, start + 2), intArrayOf(start + 1, start + 3), 0, editor.revision))
            scene.render()
            click(tick(10))
            assertEquals(Place(10, 4) to Place(10, 4), caret(), "the first match on the line")
            editor.showFound(null)
            // A drag that begins on a tick takes the thumb, and goes to nothing.
            scene.drag(Offset(x, tick(3)), listOf(Offset(x, tick(3) + 40f)))
            assertTrue(editor.scrollY > 0f, "the thumb dragged")
            assertEquals(Place(10, 4) to Place(10, 4), caret(), "a drag moves no caret")
        }
    }

    @Test
    fun aClickOnAUsesTickOffTheThumbGoesToItsColumn() {
        val text = (0 until 200).joinToString("\n") { "val name$it = used" }
        val editor = CodeEditor(text, Language.PLAIN)
        val theme = JetBrainsSchemes.darcula
        val use = CodeStripe(150, KotlinOccurrenceMarks.READ, 14)
        CodeScene(editor, theme, width, height, content = { focus -> CodeView(editor, theme, stripes = listOf(use), focusRequester = focus) }).use { scene ->
            repeat(2) { scene.render() }
            scene.click(width - ScrollLane.WIDTH / 2, ScrollLane.tickTop(150f / 200f, height.toFloat(), 1f) + 1f)
            repeat(2) { scene.render() }
            assertEquals(Place(150, 14) to Place(150, 14), editor.primary.anchor to editor.primary.caret)
        }
    }

    @Test
    fun denseFindMatchesAndProblemMarksRenderAndHitTestAcrossThousandsOfLines() {
        val lines = 6_000
        val text = (0 until lines).joinToString("\n") { "val line$it = a + a" }
        val editor = CodeEditor(text, Language.PLAIN)
        val theme = Themes.DITTO_DARK
        // Dense matches on lines 0..1999 and 4000..4999 (two matches per line) plus an isolated match at line 5500.
        val matchLines = (0 until 2_000) + (4_000 until 5_000) + listOf(5_500)
        val starts = IntArray(matchLines.size * 2)
        val ends = IntArray(matchLines.size * 2)
        var k = 0
        for (line in matchLines) {
            val base = editor.buffer.offsetOf(Place(line, 0))
            val first = base + editor.buffer.line(line).indexOf("= a") + 2
            starts[k] = first; ends[k] = first + 1; k++
            starts[k] = first + 4; ends[k] = first + 5; k++
        }
        // Warnings on 1000..1505 (away from the thumb at the top), with an error sharing pixel row 74 at line 1500, plus an isolated warning at line 3000.
        val marks = ArrayList<CodeMark>(510)
        for (line in 1_000..1_505) marks += CodeMark(Place(line, 4), Place(line, 8), error = false, message = "warn $line")
        marks += CodeMark(Place(1_500, 4), Place(1_500, 8), error = true, message = "err 1500")
        marks += CodeMark(Place(3_000, 4), Place(3_000, 8), error = false, message = "warn 3000")

        CodeScene(editor, theme, width, height, marks = marks).use { scene ->
            repeat(2) { scene.render() }
            val view = scene.layout as CodeViewState
            val x = width - (ScrollLane.WIDTH / 2).toInt()
            fun tickY(line: Int): Int = (ScrollLane.tickTop(line.toFloat() / lines.toFloat(), height.toFloat(), 1f) + 1f).toInt()
            val bg = theme.palette.background

            editor.showFound(FoundMatches(starts, ends, 0, editor.revision))
            repeat(2) { scene.render() }
            val shown = scene.render()

            // Error at line 1500 wins over warnings on the same pixel row (alpha-composited over search + warning ticks beneath).
            val under = theme.palette.warning.compositeOver(theme.palette.searchMatchStripe.compositeOver(bg))
            val expectedErr = theme.palette.error.compositeOver(under).toArgb()
            val actualErr = shown.at(x, tickY(1_500))
            assertTrue(near(expectedErr, actualErr), "error tick visible over warnings: expected=${expectedErr.toUInt().toString(16)} actual=${actualErr.toUInt().toString(16)}")
            // Dense match region at line 4500 is ticked, and isolated match at line 5500 matches single-tick colour exactly.
            assertTrue(!near(bg.toArgb(), shown.at(x, tickY(4_500))), "search tick drawn in dense region at line 4500")
            assertTrue(near(theme.palette.searchMatchStripe.compositeOver(bg).toArgb(), shown.at(x, tickY(5_500))), "isolated search tick at line 5500")
            // Empty gap at line 2500 has neither find match nor mark tick.
            assertTrue(near(bg.toArgb(), shown.at(x, tickY(2_500))), "no tick in empty gap at line 2500")
            // Isolated warning at line 3000 is drawn and hit-testable on hover and click.
            val y3000 = ScrollLane.tickTop(3_000f / lines.toFloat(), height.toFloat(), 1f) + 1f
            assertTrue(near(theme.palette.warning.compositeOver(bg).toArgb(), shown.at(x, y3000.toInt())), "warning tick at line 3000")
            scene.move(x.toFloat(), y3000)
            scene.render()
            assertEquals(PointerIcon.Hand, view.pointerIcon)
            assertEquals("warn 3000", view.problemTip?.text)
            scene.click(x.toFloat(), y3000)
            repeat(2) { scene.render() }
            assertEquals(Place(3_000, 4), editor.primary.caret)
        }
    }
}

