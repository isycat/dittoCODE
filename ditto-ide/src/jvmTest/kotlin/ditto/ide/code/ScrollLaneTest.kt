package ditto.ide.code

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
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
}
