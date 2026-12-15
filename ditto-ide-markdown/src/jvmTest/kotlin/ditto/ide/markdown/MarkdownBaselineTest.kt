package ditto.ide.markdown

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import ditto.ide.code.OffScreenScene
import ditto.ide.code.VsCodeThemes
import org.jetbrains.skia.Bitmap
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/**
 * Text's glyphs stand on the pixel row its line was placed for, at every scale: inline code's box, drawn from that
 * row, sits around the code as GitHub's does (its font's rounded descent and 0.2 em of padding below the baseline),
 * on each line.
 */
class MarkdownBaselineTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources")
    private val green by lazy { VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null) }

    @Test
    fun glyphsStandOnTheirLinesBaselineAtEveryScale() {
        val look = MarkdownLook.of(green)
        val background = look.background
        val box = look.inlineCodeBackground.compositeOver(background)
        for (density in SCALES) {
            val width = (300 * density).roundToInt()
            val height = (120 * density).roundToInt()
            val text = "H `code`\\\nH `code`\n"
            val bitmap = rendered(text, width, height, density)
            fun colour(x: Int, y: Int) = Color(bitmap.getColor(x, y))
            fun near(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) < 0.02f
            // The code boxes: the runs of rows holding box colour.
            val boxRows = (0 until height).filter { y -> (0 until width).count { x -> near(colour(x, y), box) } > 4 }
            val runs = boxRows.fold(mutableListOf<MutableList<Int>>()) { runs, y -> runs.apply { if (lastOrNull()?.last() == y - 1) last() += y else add(mutableListOf(y)) } }
            assertEquals(2, runs.size, "code boxes at ${density}x")
            // How much of the box colour a pixel holds, in the channel where box and background differ most.
            val channel = listOf(Color::red, Color::green, Color::blue).maxBy { abs(it(box) - it(background)) }
            fun coverage(x: Int, y: Int) = ((channel(colour(x, y)) - channel(background)) / (channel(box) - channel(background))).coerceIn(0f, 1f)
            fun ink(x: Int, y: Int) = colour(x, y).let { abs(it.red - background.red) + abs(it.green - background.green) + abs(it.blue - background.blue) }
            val codeMetrics = CssText.metrics(look.codeFamilyName, 0.85f * look.fontSize)
            for ((line, rows) in runs.withIndex()) {
                val middle = rows[rows.size / 2]
                val boxLeft = (0 until width).first { x -> near(colour(x, middle), box) }
                // A column of the box clear of its rounded corners and of the code's glyphs; the box's exact top and
                // bottom from its edge rows' coverage.
                val boxColumn = (boxLeft until width).first { x -> rows.all { y -> near(colour(x, y), box) } }
                val boxTop = rows.first() - coverage(boxColumn, rows.first() - 1)
                val boxBottom = rows.last() + 1 + coverage(boxColumn, rows.last() + 1)
                // The box reaches the code font's rounded ascent over the baseline and its rounded descent under it.
                val baseline = (boxTop + boxBottom) / 2f + (codeMetrics.roundedAscent - codeMetrics.roundedDescent) / 2f * density
                // The line's H: the inkiest column left of the box, its stem's bottom edge.
                val stem = (0 until boxLeft).maxBy { x -> rows.sumOf { y -> ink(x, y).toDouble() } }
                val darkest = rows.maxOf { ink(stem, it) }
                val glyphs = rows.last { y -> ink(stem, y) > 0.5f * darkest } + 1
                assertTrue(abs(glyphs - baseline) < 0.3f, "at ${density}x line ${line + 1}'s glyphs stand on row $glyphs, its code box's baseline is $baseline")
            }
        }
    }

    @Test
    fun linesStandOnChromiumsBaselinePixelAtEveryScale() {
        val look = MarkdownLook.of(green)
        val background = look.background
        // Chromium's baseline in a line of text: its top, then the font's rounded ascent and half the rest rounded down.
        val baseline = CssText.metrics(look.bodyFamilyName, look.fontSize).baseline(look.lineHeight)
        for (density in SCALES) {
            val width = (200 * density).roundToInt()
            val height = (160 * density).roundToInt()
            val text = "H\\\nH `code`\\\nH <kbd>K</kbd>\\\nH\n"
            val bitmap = rendered(text, width, height, density)
            fun ink(x: Int, y: Int) = Color(bitmap.getColor(x, y)).let { abs(it.red - background.red) + abs(it.green - background.green) + abs(it.blue - background.blue) }
            // Left of the scrollbar, which shows over the right edge where the text runs past the view.
            val stem = (0 until width - (ditto.ide.code.ScrollLane.WIDTH * density).roundToInt()).maxBy { x -> (0 until height).sumOf { y -> ink(x, y).toDouble() } }
            val darkest = (0 until height).maxOf { ink(stem, it) }
            // Each H's stem's bottom edge: the first row below an inked run.
            val bottoms = (1 until height).filter { y -> ink(stem, y - 1) > 0.5f * darkest && ink(stem, y) <= 0.5f * darkest }
            // The page's 32 px of padding, then the lines, each placed to the pixel from its exact top. A line holding
            // inline code is a line box reaching as low as the code's own (its 20.4 px line, 1.5 of its 13.6 px).
            val codeLine = CssText.unit(look.lineHeight / look.fontSize * look.codeFontSize)
            val codeAbove = CssText.metrics(look.codeFamilyName, look.codeFontSize).baseline(codeLine)
            val tall = listOf(look.lineHeight, maxOf(baseline, codeAbove) + maxOf(look.lineHeight - baseline, codeLine - codeAbove), look.lineHeight)
            val tops = tall.runningFold(0f) { top, line -> top + line }
            val chromium = tops.mapIndexed { i, top -> (density * (PAGE + top + if (i == 1) maxOf(baseline, codeAbove) else baseline)).roundToInt() }
            assertEquals(chromium, bottoms, "baselines at ${density}x")
        }
    }

    private fun rendered(text: String, width: Int, height: Int, density: Float): Bitmap {
        val state = MarkdownViewState()
        return OffScreenScene(width, height, density) { MarkdownView(text, green, Modifier, state = state) }.use { scene ->
            var time = 0L
            scene.renderUntil("the text read", { ++time * 16_666_667L }) { state.readText == text }
            repeat(3) { scene.render(++time * 16_666_667L) }
            Bitmap.makeFromImage(scene.render(++time * 16_666_667L))
        }
    }

    private companion object {
        val SCALES = listOf(1f, 1.125f, 1.25f, 1.375f, 1.5f, 1.75f, 2f, 2.5f)

        /** The page's padding, GitHub's file view's. */
        const val PAGE = 32f
    }
}
