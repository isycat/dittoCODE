package ditto.ide.markdown

import androidx.compose.ui.Modifier
import ditto.ide.code.OffScreenScene
import ditto.ide.code.VsCodeThemes
import ditto.ide.textmate.TextMateWarmup
import toolkit.files.filePath
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Inline code is drawn in a box that holds its text, as GitHub draws it, a line of nothing else included: a line of
 * code alone has no text of the page's font to set its baseline by, so the box stood a few pixels above its glyphs.
 */
class InlineCodeBoxTest {
    private class Picture(val pixels: ByteArray, val width: Int, val height: Int) {
        fun at(x: Int, y: Int): Int = (0 until 3).fold(0) { sum, c -> sum + (pixels[(y * width + x) * 4 + c].toInt() and 0xFF) }
    }

    private fun render(text: String, density: Float): Picture {
        val theme = VsCodeThemes.theme(VsCodeThemes.githubDark(), name = "GitHub Dark Default", source = "test")
        val state = MarkdownViewState()
        val scene = OffScreenScene((600 * density).toInt(), (240 * density).toInt(), density) { MarkdownView(text, theme, Modifier, base = Path.of(System.getProperty("user.dir")).filePath, state = state) }
        try {
            var time = 0L
            scene.render(time)
            scene.renderUntil("read", { ++time * 16_666_667L }) { state.readText == text }
            scene.render(++time * 16_666_667L)
            TextMateWarmup.settle()
            repeat(10) { scene.render(++time * 16_666_667L) }
            val image = scene.render(++time * 16_666_667L)
            return Picture(org.jetbrains.skia.Bitmap.makeFromImage(image).readPixels()!!, image.width, image.height)
        } finally {
            scene.close()
        }
    }

    @Test
    fun aLineOfCodeAloneStandsInItsBox() {
        for (density in listOf(1f, 1.5f, 2f)) {
            val picture = render("`moonshine check`", density)
            val background = picture.at(2, 2)
            // The box's rows: those with pixels beside the page's own; its colour, the one most of them have.
            val rows = (0 until picture.height).filter { y -> (0 until picture.width).any { x -> picture.at(x, y) != background } }
            val top = rows.first()
            val bottom = rows.last()
            val box = picture.at((picture.width * 0.0).toInt() + (48 * density).toInt() + 2, (top + bottom) / 2)
            // The glyphs' rows: pixels clearly lighter than the box.
            val glyphRows = (top..bottom).filter { y -> (0 until picture.width).any { x -> picture.at(x, y) > box + 90 } }
            val above = glyphRows.first() - top
            val below = bottom - glyphRows.last()
            assertTrue(above >= 1 && below >= 1, "the glyphs stand inside the box at ${density * 100}%: $above px above them, $below below")
            assertTrue(kotlin.math.abs(above - below) <= (3 * density).toInt() + 1, "the glyphs stand about in the box's middle at ${density * 100}%: $above px above them, $below below")
        }
    }

    /** GitHub's `tr:nth-child(2n)`: a table's second body row is striped, its first, third and its head are not. */
    @Test
    fun everySecondBodyRowOfATableIsStriped() {
        val picture = render("| Name | Note |\n|---|---|\n| one | first |\n| two | second |\n| three | third |\n", 1f)
        val background = picture.at(2, 2)
        // The first column's cells, beside their text: the colour of each row at 4 px into the table's first cell, left of its text.
        val x = 32 + 4
        val colours = (0 until picture.height).map { picture.at(x, it) }
        // Row bands: runs of one colour between the table's lines.
        val bands = colours.fold(mutableListOf<Pair<Int, Int>>()) { runs, c -> if (runs.isNotEmpty() && runs.last().first == c) runs[runs.size - 1] = c to runs.last().second + 1 else runs += c to 1; runs }
            .filter { it.second > 12 }.map { it.first }
        // The page above the table, its head, its three body rows, the page below: only the second body row is not the page's colour.
        val striped = bands.withIndex().filter { it.value != background }.map { it.index }
        assertTrue(bands.size == 6 && striped == listOf(3), "only the second body row is striped, bands $bands against the page's $background")
    }
}
