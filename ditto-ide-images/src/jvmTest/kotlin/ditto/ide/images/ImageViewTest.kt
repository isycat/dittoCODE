package ditto.ide.images

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import toolkit.files.filePath
import toolkit.ui.EditorTheme
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A picture opens in a view alone (IDE-146): at its own size, a pixel a CSS pixel, scaled down evenly where it does not fit. */
@OptIn(ExperimentalTestApi::class)
class ImageViewTest {
    private val directory: Path = Files.createTempDirectory("ditto-images")

    private fun png(name: String, width: Int, height: Int): Path {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().apply {
            color = java.awt.Color(0x3d, 0x8b, 0xd6)
            fillRect(0, 0, width, height)
            color = java.awt.Color(0xe5, 0xb5, 0x67)
            fillOval(width / 4, height / 4, width / 2, height / 2)
            dispose()
        }
        return directory.resolve(name).also { ImageIO.write(image, "png", it.toFile()) }
    }

    private fun open(file: Path) = runBlocking { ImageDocument.read(file.filePath) }

    private fun bounds(document: ImageDocument, width: Int, height: Int): DpRect {
        var found: DpRect? = null
        runComposeUiTest {
            setContent { EditorTheme { document.Content(Modifier.size(width.dp, height.dp)) } }
            waitForIdle()
            found = onNodeWithContentDescription(document.file.name).getBoundsInRoot()
            System.getProperty("ditto.ide.captures")?.let { dir ->
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "image-${document.file.name}"))
            }
        }
        return found!!
    }

    @Test
    fun aPictureShowsAtItsOwnSizeInTheMiddle() {
        val shown = bounds(open(png("small.png", 120, 80)), 600, 400)
        assertEquals(120f, (shown.right - shown.left).value, 0.5f)
        assertEquals(80f, (shown.bottom - shown.top).value, 0.5f)
        assertEquals(240f, shown.left.value, 0.5f, "centred across")
        assertEquals(160f, shown.top.value, 0.5f, "centred down")
    }

    @Test
    fun aPictureLargerThanTheViewIsScaledDownEvenlyToFit() {
        val shown = bounds(open(png("large.png", 1600, 800)), 600, 400)
        assertEquals(600f, (shown.right - shown.left).value, 0.5f)
        assertEquals(300f, (shown.bottom - shown.top).value, 0.5f, "its proportions kept")
    }

    @Test
    fun aFileThatIsNoPictureSaysSo() {
        val file = directory.resolve("broken.png").also { Files.writeString(it, "not a picture") }
        val failure = assertFailsWith<IllegalArgumentException> { open(file) }
        assertTrue("broken.png" in failure.message.orEmpty(), failure.message)
    }
}
