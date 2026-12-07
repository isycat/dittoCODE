package ditto.ide.markdown

import ditto.ide.code.OffScreenScene
import androidx.compose.ui.Modifier
import ditto.ide.code.CodeScene
import ditto.ide.code.CodeTheme
import ditto.ide.code.VsCodeThemes
import ditto.ide.textmate.TextMateWarmup
import org.jetbrains.skia.EncodedImageFormat
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import org.junit.jupiter.api.Test

/** Markdown rendered off the screen, as VS Code's preview renders it, for side-by-side comparison with VS Code's own. */
class MarkdownViewTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/test/resources")

    /** [theme]'s rendering of the sample, [width] by [height] CSS pixels at one pixel each, as Edge draws VS Code's. */
    private fun render(theme: CodeTheme, name: String = "sample", width: Int = 1000, height: Int = 1600): org.jetbrains.skia.Image {
        val text = resources.resolve("markdown/$name.md").readText()
        val state = MarkdownViewState()
        val scene = OffScreenScene(width, height, 1f) {
            MarkdownView(text, theme, Modifier, base = resources.resolve("markdown"), state = state)
        }
        try {
            var time = 0L
            scene.render(time)
            // The text is read off the interface's thread; then its code blocks ask for their grammars, and wait for them.
            scene.renderUntil("the sample read", { ++time * 16_666_667L }) { state.readText == text }
            scene.render(++time * 16_666_667L)
            TextMateWarmup.settle()
            repeat(10) { scene.render(++time * 16_666_667L) }
            return scene.render(++time * 16_666_667L)
        } finally {
            scene.close()
        }
    }

    @Test
    fun theSampleRendersUnderGreen() {
        val captures = CodeScene.captures ?: return
        val green = VsCodeThemes.fromSettings(resources.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null)
        for (name in listOf("sample", "mini")) {
            val file = captures.resolve("markdown-$name-green.png")
            file.parent.createDirectories()
            file.writeBytes(render(green, name).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
