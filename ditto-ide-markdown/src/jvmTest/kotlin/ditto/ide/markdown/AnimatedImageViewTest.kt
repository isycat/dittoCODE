package ditto.ide.markdown

import toolkit.files.filePath
import androidx.compose.ui.Modifier
import ditto.ide.code.OffScreenScene
import ditto.ide.code.VsCodeThemes
import java.nio.file.Path
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/** An animated gif or webp in a markdown view plays: as it is drawn, its frames come one after another (IDE-12). */
class AnimatedImageViewTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources")

    private fun coloursSeen(file: String): Set<String> {
        val theme = VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null)
        val state = MarkdownViewState()
        val text = "![moving]($file)\n"
        val scene = OffScreenScene(200, 100, 1f) { MarkdownView(text, theme, Modifier, base = resources.resolve("markdown").filePath, state = state) }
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
}
