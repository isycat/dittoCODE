package ditto.ide.markdown

import toolkit.files.filePath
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

/**
 * Markdown rendered off the screen, for side-by-side comparison with GitHub's rendering of the same files (GitHub's HTML
 * for the file in github-markdown-css 5.9.0, drawn by Chromium at the same width and in the same fonts).
 */
class MarkdownViewTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources")

    /** [theme]'s rendering of the sample, [width] by [height] CSS pixels at one pixel each. */
    private fun render(theme: CodeTheme, name: String = "sample", width: Int = 1000, height: Int = 1600): org.jetbrains.skia.Image {
        val text = resources.resolve("markdown/$name.md").readText()
        val state = MarkdownViewState()
        val scene = OffScreenScene(width, height, 1f) {
            MarkdownView(text, theme, Modifier, base = resources.resolve("markdown").filePath, state = state)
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
        val green = VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null)
        // wraps: lines a narrow view breaks (paths, inline code, a long task), beside GitHub's at the same width.
        for ((name, size) in listOf("sample" to (1000 to 1600), "mini" to (1000 to 1600), "project-tenets" to (1000 to 2400), "documents/3d-mice" to (1000 to 3000), "wraps" to (520 to 900), "html-tables" to (1000 to 1100), "html-tables" to (600 to 1100))) {
            val file = captures.resolve("markdown-${name.substringAfterLast('/')}${if (size.first == 1000) "" else "-${size.first}"}-green.png")
            file.parent.createDirectories()
            file.writeBytes(render(green, name, width = size.first, height = size.second).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
