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
 * A table's columns are as wide as their widest cell, so no cell wraps while the table has room: the padding round
 * inline code is part of its cell's width, as it is drawn (a space's width in its place left the cell short and its last
 * word on a second line).
 */
class TableWidthsTest {
    private fun tableHeight(text: String, density: Float = 1f): Int {
        val theme = VsCodeThemes.theme(VsCodeThemes.githubDark(), name = "GitHub Dark Default", source = "test")
        val state = MarkdownViewState()
        val scene = OffScreenScene((900 * density).toInt(), (400 * density).toInt(), density) { MarkdownView(text, theme, Modifier, base = Path.of(System.getProperty("user.dir")).filePath, state = state) }
        try {
            var time = 0L
            scene.render(time)
            scene.renderUntil("read", { ++time * 16_666_667L }) { state.readText == text }
            scene.render(++time * 16_666_667L)
            TextMateWarmup.settle()
            repeat(10) { scene.render(++time * 16_666_667L) }
            val image = scene.render(++time * 16_666_667L)
            val pixels = org.jetbrains.skia.Bitmap.makeFromImage(image).readPixels()!!
            val background = pixels.copyOfRange(0, 4)
            val width = image.width
            var bottom = 0
            for (y in 0 until image.height) {
                val row = y * width * 4
                if ((0 until width).any { x -> !pixels.copyOfRange(row + x * 4, row + x * 4 + 4).contentEquals(background) }) bottom = y
            }
            return bottom
        } finally {
            scene.close()
        }
    }

    @Test
    fun inlineCodeInTheWidestCellDoesNotWrapIt() {
        val head = "| Name | Count | Note |\n|------|:-----:|------|\n| first row | 12 | the second row |\n"
        val withCode = tableHeight(head + "| second row | 345 | plain text, `code` and bold |\n")
        // The same words with no code in them: the cell is one line, and so is the first.
        val plain = tableHeight(head + "| second row | 345 | plain text, code and bold |\n")
        // A line holding inline code is a pixel taller than one without; a second line is 24 px.
        assertTrue(withCode - plain in 0..2, "the cell with inline code stands on one line: the table is $withCode px tall, $plain without code")
    }

    @Test
    fun plainCellsDoNotWrapAtAnyDisplayScale() {
        for (density in listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 2.25f, 2.5f, 3f)) {
            // Each column's widest cell is another: the head's word, the figures, the last row's two words.
            val table = tableHeight("| Name  | Count | Note |\n|---|--:|---|\n| alpha | 1 | first row |\n| beta | 20 | second row |\n", density)
            // The same rows with no cell that could wrap.
            val short = tableHeight("| N  | C | N |\n|---|--:|---|\n| a | 1 | f |\n| b | 2 | s |\n", density)
            assertTrue(table - short in -2..2, "every cell stands on one line at ${density * 100}%: the table is $table px tall, $short with single letters")
        }
    }
}
