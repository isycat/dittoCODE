package ditto.ide.markdown

import toolkit.files.filePath
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import ditto.ide.code.OffScreenScene
import ditto.ide.code.VsCodeThemes
import java.nio.file.Path
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An animated gif or webp in a markdown view plays: as it is drawn, its frames come one after another (IDE-12). */
class AnimatedImageViewTest {

    private fun coloursSeen(file: String): Set<String> {
        val theme = VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null)
        val state = MarkdownViewState()
        val text = "![moving]($file)\n"
        val scene = OffScreenScene(200, 100, 1f) { MarkdownView(text, theme, Modifier, base = Fixtures.editor.resolve("pictures").filePath, state = state) }
        val seen = LinkedHashSet<String>()
        try {
            var time = 0L
            scene.render(time)
            scene.renderUntil("read", { ++time * 16_666_667L }) { state.readText == text }
            // Real time passes between frames, as the picture's own timing is real time.
            val deadline = System.nanoTime() + 10_000_000_000L
            while (seen.size < 3 && System.nanoTime() < deadline) {
                val image = scene.render(++time * 16_666_667L)
                System.getenv("DITTOCODE_TEST_SHOTS")?.let { java.io.File(it, "anim-${file.substringAfterLast('.')}.png").writeBytes(image.encodeToData()!!.bytes) }
                val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
                // Inside the picture, which stands at the page padding's 32 px from the top and left.
                val colour = bitmap.getColor(44, 46)
                val r = org.jetbrains.skia.Color.getR(colour); val g = org.jetbrains.skia.Color.getG(colour); val b = org.jetbrains.skia.Color.getB(colour)
                when {
                    r > 150 && g < 80 && b < 80 -> seen += "red"
                    b > 150 && r < 80 && g < 80 -> seen += "blue"
                    g > 150 && r < 80 && b < 80 -> seen += "green"
                }
                Thread.sleep(16)
            }
        } finally {
            scene.close()
        }
        return seen
    }

    @Test
    fun anAnimatedGifPlaysItsFrames() {
        val seen = coloursSeen("animated/rgb.gif")
        assertTrue(seen.size >= 2, "frames seen: $seen")
    }

    @Test
    fun anAnimatedWebpPlaysItsFrames() {
        val seen = coloursSeen("animated/rgb.webp")
        assertTrue(seen.size >= 2, "frames seen: $seen")
    }

    /** Animated GIF ticks invalidate only the image's isolated graphicsLayer, never redrawing sibling content (IDE-77). */
    @Test
    fun animatedGifTicksDoNotRedrawSiblingLayers() {
        val theme = VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null)
        val state = MarkdownViewState()
        val text = "# Heading\n\nParagraph before.\n\n![moving](animated/rgb.gif)\n\nParagraph after.\n"
        var siblingDraws = 0
        val scene = OffScreenScene(400, 300, 1f) {
            Column {
                Box(Modifier.fillMaxWidth().height(20.dp).graphicsLayer().drawBehind { siblingDraws++ })
                MarkdownView(text, theme, Modifier, base = Fixtures.editor.resolve("pictures").filePath, state = state)
            }
        }
        try {
            var time = 0L
            scene.render(time)
            scene.renderUntil("read", { ++time * 16_666_667L }) { state.readText == text }
            // Settle initial layout & picture load.
            repeat(5) { scene.render(++time * 16_666_667L) }
            val drawsAfterSettle = siblingDraws
            val seen = LinkedHashSet<Int>()
            val deadline = System.nanoTime() + 10_000_000_000L
            while (seen.size < 3 && System.nanoTime() < deadline) {
                val image = scene.render(++time * 16_666_667L)
                val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
                // Sample inside the rendered GIF area below the sibling header + heading + paragraph.
                for (y in 90..220 step 10) {
                    val c = bitmap.getColor(44, y)
                    val r = org.jetbrains.skia.Color.getR(c)
                    val g = org.jetbrains.skia.Color.getG(c)
                    val b = org.jetbrains.skia.Color.getB(c)
                    if (r > 150 && g < 80 && b < 80) seen += 1
                    else if (g > 150 && r < 80 && b < 80) seen += 2
                    else if (b > 150 && r < 80 && g < 80) seen += 3
                }
                Thread.sleep(16)
            }
            assertTrue(seen.size >= 2, "GIF played across frames: $seen")
            assertEquals(drawsAfterSettle, siblingDraws, "sibling graphicsLayer must not redraw while GIF animates")
        } finally {
            scene.close()
        }
    }
}
