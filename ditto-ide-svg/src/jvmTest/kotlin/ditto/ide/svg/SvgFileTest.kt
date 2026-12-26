package ditto.ide.svg

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import ditto.ide.LanguageModule
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import ditto.ide.code.Themes
import org.jetbrains.skia.Bitmap
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import toolkit.files.filePath

/** SVG's files (IDE-146): found by extension, coloured as XML, and their picture beside them as they change. */
class SvgFileTest {
    private val theme = Themes.DITTO_DARK

    private fun drawSvg(text: String, directory: String?, width: Float, height: Float, density: Float) =
        kotlinx.coroutines.runBlocking { ditto.ide.svg.drawSvg(text, directory, width, height, density) }

    private fun svg(fill: String, size: Int = 100) =
        "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"$size\" height=\"$size\">\n  <rect width=\"$size\" height=\"$size\" fill=\"$fill\"/>\n</svg>\n"

    @Test
    fun aFileIsFoundByItsExtension() {
        assertSame(SvgModule, LanguageModule.of(SvgLanguage), "found on the class path, as a JVM finds modules")
        assertSame(SvgLanguage, Language.forFile("a/logo.svg"))
    }

    @Test
    fun itIsColouredAsXml() {
        val lexer = SvgLanguage.lexer()
        var state = lexer.start
        val kinds = HashMap<String, String>()
        for (line in "<!-- A remark -->\n<svg width=\"10\">\n</svg>\n".lines()) {
            val out = LineTokens()
            state = lexer.line(line, state, out)
            val data = out.toArray()
            for (i in data.indices step 3) kinds[line.substring(data[i], data[i + 1]).trim()] = HighlightKey.byId(data[i + 2]).name
        }
        assertTrue(kinds.any { (text, kind) -> "A remark" in text && "COMMENT" in kind }, "$kinds")
        assertTrue(kinds.any { (text, kind) -> "10" in text && "STRING" in kind }, "$kinds")
    }

    @Test
    fun anElementLeftOpenIndents() {
        for (line in listOf("<svg>", "  <g transform=\"a>b\">", "<defs")) {
            assertEquals(line.endsWith(">"), SvgLanguage.indentsAfter(line), line)
        }
        for (line in listOf("<rect/>", "<rect width=\"1\" />", "<title>a</title>", "</g>", "<?xml version=\"1.0\"?>")) assertFalse(SvgLanguage.indentsAfter(line), line)
    }

    @Test
    fun itIsDrawnAtItsSizeToFitAtTheScreensPixels() {
        val own = assertIs<SvgDrawing.Drawn>(drawSvg(svg("#f00"), null, 600f, 400f, 1f))
        assertEquals(100 to 100, own.picture.width to own.picture.height)
        val fitted = assertIs<SvgDrawing.Drawn>(drawSvg(svg("#f00", 1000), null, 600f, 400f, 2f))
        assertEquals(800 to 800, fitted.picture.width to fitted.picture.height)
        assertEquals(1000f, fitted.width)
        assertTrue(assertIs<SvgDrawing.Failed>(drawSvg("<svg", null, 600f, 400f, 1f)).message.isNotBlank())
    }

    @Test
    fun aPictureItNamesIsReadBesideIt() {
        val directory = Files.createTempDirectory("ditto-svg")
        val image = java.awt.image.BufferedImage(10, 10, java.awt.image.BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply { color = java.awt.Color.GREEN; fillRect(0, 0, 10, 10); dispose() }
        ImageIO.write(image, "png", directory.resolve("green.png").toFile())
        val text = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><image href=\"green.png\" width=\"10\" height=\"10\"/></svg>"
        val drawn = assertIs<SvgDrawing.Drawn>(drawSvg(text, directory.toString(), 100f, 100f, 1f))
        assertEquals(1f, drawn.picture.toPixelMap()[5, 5].green)
    }

    private fun pixel(scene: CodeScene, x: Int, y: Int): Int = Bitmap.makeFromImage(scene.render()).use { it.getColor(x, y) }

    @Test
    fun thePictureFollowsTheTextAndKeepsTheLastWhereItIsWrong() {
        val red = 0xffff0000.toInt()
        val blue = 0xff0000ff.toInt()
        val text = androidx.compose.runtime.mutableStateOf(svg("#f00"))
        val directory = Files.createTempDirectory("ditto-svg").filePath
        CodeScene(CodeEditor(text.value, SvgLanguage), theme, 800, 400, content = { SvgFile(text.value, directory, "a.svg", theme, Modifier) }).use { scene ->
            fun capture(name: String) =
                System.getProperty("ditto.ide.captures")?.let { scene.save(scene.render(), Path.of(it).createDirectories().resolve("svg-$name.png")) }
            fun set(next: String) = ditto.ide.code.onUi { text.value = next }
            scene.renderUntil("drawn", limitSeconds = 20) { pixel(scene, 400, 200) == red }
            capture("first")
            assertNotEquals(red, pixel(scene, 340, 200), "at its own size, in the middle")
            set(svg("#00f"))
            scene.renderUntil("drawn again", limitSeconds = 20) { pixel(scene, 400, 200) == blue }
            val background = pixel(scene, 2, 398)
            val top = pixel(scene, 100, 30)
            set("<svg")
            scene.renderUntil("why it is wrong", limitSeconds = 20) { pixel(scene, 100, 30) != top }
            capture("wrong")
            assertEquals(blue, pixel(scene, 400, 200), "the picture as it last was")
            assertEquals(background, pixel(scene, 2, 398))
        }
    }
}
