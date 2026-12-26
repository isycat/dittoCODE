package ditto.ide.svg

import androidx.compose.ui.graphics.toPixelMap
import ditto.ide.Disk
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import toolkit.files.FilePath

/** A page's SVGs, drawn by the browser: the sizes, the style sheet, the text and the files beside them, as the desktop's (svg.rs). */
class SvgInBrowserTest {
    private fun svg(attributes: String, inside: String) = "<svg xmlns=\"http://www.w3.org/2000/svg\" $attributes>$inside</svg>"

    @Test
    fun drawnToFitAtTheScreensPixelsByItsStyleSheet() = runTest {
        val square = svg("width=\"1000\" height=\"500\"", "<style>.a { fill: #ff0000 }</style><rect class=\"a\" width=\"500\" height=\"500\"/>")
        val drawn = assertIs<SvgDrawing.Drawn>(drawSvg(square, null, 600f, 100f, 2f))
        assertEquals(listOf(1000f, 500f, 400f, 200f), listOf(drawn.width, drawn.height, drawn.picture.width.toFloat(), drawn.picture.height.toFloat()))
        val pixels = drawn.picture.toPixelMap()
        assertEquals(1f, pixels[100, 100].red)
        assertEquals(1f, pixels[100, 100].alpha)
        assertEquals(0f, pixels[300, 100].alpha)
    }

    @Test
    fun sizedByItsViewBoxAndItsUnits() = runTest {
        for ((attributes, size) in listOf("viewBox=\"0 0 30 20\"" to (30f to 20f), "width=\"1in\" height=\"50%\" viewBox=\"0 0 10 20\"" to (96f to 10f), "" to (100f to 100f))) {
            val drawn = assertIs<SvgDrawing.Drawn>(drawSvg(svg(attributes, ""), null, 0f, 0f, 1f))
            assertEquals(size, drawn.width to drawn.height, attributes)
        }
    }

    @Test
    fun textIsDrawn() = runTest {
        val drawn = assertIs<SvgDrawing.Drawn>(drawSvg(svg("width=\"40\" height=\"20\"", "<text x=\"2\" y=\"16\" font-size=\"16\">Ab</text>"), null, 0f, 0f, 1f))
        val pixels = drawn.picture.toPixelMap()
        assertTrue((0 until 40).any { x -> (0 until 20).any { y -> pixels[x, y].alpha > 0f } })
    }

    @Test
    fun aPictureItNamesIsReadBesideIt() = runTest {
        // One green pixel.
        Disk.writeWhole(FilePath.of("/svg-test/green.gif")) { it(Base64.decode("R0lGODlhAQABAIAAAAD/AAAAACwAAAAAAQABAAACAkQBADs=")) }
        val drawn = assertIs<SvgDrawing.Drawn>(drawSvg(svg("width=\"10\" height=\"10\"", "<image href=\"green.gif\" width=\"10\" height=\"10\"/>"), "/svg-test", 0f, 0f, 1f))
        assertEquals(1f, drawn.picture.toPixelMap()[5, 5].green)
        assertEquals(1f, drawn.picture.toPixelMap()[5, 5].alpha)
    }

    @Test
    fun oneThatIsNotSvgSaysWhy() = runTest {
        assertTrue("line 1" in assertIs<SvgDrawing.Failed>(drawSvg("<svg", null, 0f, 0f, 1f)).message)
        assertIs<SvgDrawing.Failed>(drawSvg("<a/>", null, 0f, 0f, 1f))
    }
}
