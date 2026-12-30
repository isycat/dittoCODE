package ditto.ide.images

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import toolkit.files.filePath
import toolkit.ui.EditorColors
import toolkit.ui.EditorTheme
import toolkit.ui.LocalColors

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

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theWheelZoomsAtThePointerAndTheMiddleButtonMovesThePicture() = runComposeUiTest {
        val document = open(png("small.png", 120, 80))
        setContent { EditorTheme { document.Content(Modifier.size(600.dp, 400.dp)) } }
        fun shown() = onNodeWithContentDescription("small.png").getBoundsInRoot()
        val rest = shown()
        // Zoomed about its left top corner, which stays where it is.
        onRoot().performMouseInput {
            moveTo(Offset(rest.left.toPx(), rest.top.toPx()))
            scroll(-3f)
        }
        waitForIdle()
        val zoomed = shown()
        assertTrue((zoomed.right - zoomed.left).value > 160f, "zoomed: $zoomed")
        assertEquals(rest.left.value, zoomed.left.value, 1f)
        assertEquals(rest.top.value, zoomed.top.value, 1f)
        onRoot().performMouseInput {
            moveTo(Offset(300f, 200f))
            press(MouseButton.Tertiary)
            moveBy(Offset(40f, 30f))
            release(MouseButton.Tertiary)
        }
        waitForIdle()
        val moved = shown()
        assertTrue(moved.left > zoomed.left && moved.top > zoomed.top, "moved: $moved")
    }

    @Test
    fun aFileThatIsNoPictureSaysSo() {
        val file = directory.resolve("broken.png").also { Files.writeString(it, "not a picture") }
        val failure = assertFailsWith<IllegalArgumentException> { open(file) }
        assertTrue("broken.png" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aFileThatIsNoPictureOpensInATabThatSaysSo() = runComposeUiTest {
        val document = UnreadImageDocument(directory.resolve("broken.png").filePath)
        setContent { EditorTheme { document.Content(Modifier.size(600.dp, 400.dp)) } }
        onNodeWithText("broken.png does not read").assertExists()
        onNodeWithText("broken.png is not a picture this program reads").assertExists()
        save("unread")
    }

    @Test
    fun aSeeThroughPictureShowsOnPlainGroundWhateverThemeTheCodeHas() {
        val image = BufferedImage(200, 200, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().apply {
            color = java.awt.Color(0x8f, 0x63, 0xff)
            fillRect(80, 80, 40, 40)
            dispose()
        }
        val file = directory.resolve("clear.png").also { ImageIO.write(image, "png", it.toFile()) }
        val document = open(file)
        runComposeUiTest {
            setContent {
                EditorTheme { CompositionLocalProvider(LocalColors provides EditorColors(window = Color(0xFF111118))) { document.Content(Modifier.size(600.dp, 400.dp)) } }
            }
            waitForIdle()
            val shown = onRoot().captureToImage().toAwtImage()
            // Round the picture, clear of what is said of it at the foot.
            val colours = HashSet<Int>()
            for (y in 90 until 310) for (x in 0 until shown.width) colours += shown.getRGB(x, y)
            assertEquals(setOf(0xFF0B0B10.toInt(), 0xFF8F63FF.toInt()), colours, "one ground, under the picture's clear parts too")
            save("clear")
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.save(name: String) {
        System.getProperty("ditto.ide.captures")?.let { dir -> ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "image-$name.png")) }
    }

    private fun animatedGif(frames: Int = 3): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("gif").next()
        val out = java.io.ByteArrayOutputStream()
        val stream = ImageIO.createImageOutputStream(out)
        writer.output = stream
        writer.prepareWriteSequence(null)
        val palette = arrayOf(java.awt.Color.RED, java.awt.Color.GREEN, java.awt.Color.BLUE)
        for (i in 0 until frames) {
            val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply { color = palette[i % palette.size]; fillRect(0, 0, 16, 16); dispose() }
            val meta = writer.getDefaultImageMetadata(javax.imageio.ImageTypeSpecifier.createFromRenderedImage(image), null)
            val root = meta.getAsTree(meta.nativeMetadataFormatName) as javax.imageio.metadata.IIOMetadataNode
            val control = javax.imageio.metadata.IIOMetadataNode("GraphicControlExtension")
            control.setAttribute("disposalMethod", "none")
            control.setAttribute("userInputFlag", "FALSE")
            control.setAttribute("transparentColorFlag", "FALSE")
            control.setAttribute("delayTime", "2")
            control.setAttribute("transparentColorIndex", "0")
            root.appendChild(control)
            meta.setFromTree(meta.nativeMetadataFormatName, root)
            writer.writeToSequence(javax.imageio.IIOImage(image, null, meta), null)
        }
        writer.endWriteSequence()
        stream.close()
        return out.toByteArray()
    }

    /** Playing an animated GIF in PictureView never recomposes its surrounding view on frame ticks (IDE-77). */
    @Test
    fun animatedPictureDoesNotRecomposeOnFrameTicks() {
        val picture = ditto.ide.pictures.Picture.decode(animatedGif(3))
        assertEquals(3, picture.frames, "animated fixture has 3 frames")
        var compositions = 0
        try {
            runComposeUiTest {
                mainClock.autoAdvance = false
                setContent {
                    EditorTheme {
                        compositions++
                        androidx.compose.foundation.layout.Box(Modifier.size(200.dp, 200.dp)) {
                            PictureView(picture, "rgb.gif")
                        }
                    }
                }
                mainClock.advanceTimeByFrame()
                val afterFirst = compositions
                repeat(4) {
                    mainClock.advanceTimeBy(30L)
                    mainClock.advanceTimeByFrame()
                }
                assertEquals(afterFirst, compositions, "PictureView host must not recompose when animated frames advance")
                assertTrue(picture.cachedFrame(1) != null, "frames are cached for lock-free playback after first pass")
            }
        } finally {
            picture.release()
        }
    }

    /** Same image opened in a split view shares its decoded picture while keeping independent zoom and pan (CODE-24). */
    @Test
    fun anotherViewSharesPictureWithIndependentZoom() = runComposeUiTest {
        val first = open(png("split.png", 120, 80))
        val second = first.anotherView?.invoke() as? ImageDocument
        assertTrue(second != null && second !== first && second.picture === first.picture && second.file == first.file)
        setContent {
            EditorTheme {
                androidx.compose.foundation.layout.Row(Modifier.size(800.dp, 400.dp)) {
                    first.Content(Modifier.size(400.dp, 400.dp))
                    second.Content(Modifier.size(400.dp, 400.dp))
                }
            }
        }
        waitForIdle()
        val nodes = onAllNodes(androidx.compose.ui.test.hasContentDescription("split.png"))
        val leftBefore = nodes[0].getBoundsInRoot()
        val rightBefore = nodes[1].getBoundsInRoot()
        onRoot().performMouseInput {
            moveTo(Offset(leftBefore.left.toPx() + 10f, leftBefore.top.toPx() + 10f))
            scroll(-3f)
        }
        waitForIdle()
        val leftAfter = nodes[0].getBoundsInRoot()
        val rightAfter = nodes[1].getBoundsInRoot()
        assertTrue((leftAfter.right - leftAfter.left).value > (leftBefore.right - leftBefore.left).value + 20f, "left pane zoomed")
        assertEquals((rightBefore.right - rightBefore.left).value, (rightAfter.right - rightAfter.left).value, 0.5f, "right pane kept its own zoom")
    }
}
