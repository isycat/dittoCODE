package ditto.ide.markdown

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An animated gif or webp in a markdown file has its frames, each its time, and each frame its own picture (IDE-12). */
class AnimatedPictureTest {
    private fun bytes(name: String) = checkNotNull(javaClass.getResourceAsStream("/markdown/animated/$name")).readBytes()

    /** The colour at the middle of [frame]: red, green or blue wins. */
    private fun dominant(frame: ImageBitmap): String {
        val c = frame.toPixelMap()[frame.width / 2, frame.height / 2]
        return when {
            c.red > 0.6f && c.blue < 0.4f && c.green < 0.4f -> "red"
            c.blue > 0.6f && c.red < 0.4f && c.green < 0.4f -> "blue"
            c.green > 0.6f && c.red < 0.4f && c.blue < 0.4f -> "green"
            else -> "?"
        }
    }

    private fun checkAnimated(name: String) {
        val picture = Pictures.decode(bytes(name))
        assertEquals(3, picture.frames, "$name frames")
        assertEquals(listOf(100, 100, 100), picture.durations.toList(), "$name durations")
        assertEquals(listOf("red", "blue", "green"), (0 until 3).map { dominant(picture.frame(it)) }, name)
        // Round and round: the frame after the last is the first again.
        assertEquals("red", dominant(picture.frame(0)))
        assertTrue(picture.first.width == 24 && picture.first.height == 16)
    }

    @Test
    fun anAnimatedGifHasItsFramesAndTheirTimes() = checkAnimated("rgb.gif")

    @Test
    fun anAnimatedWebpHasItsFramesAndTheirTimes() = checkAnimated("rgb.webp")

    @Test
    fun aStillPictureIsOneFrame() {
        val png = javax.imageio.ImageIO.write(java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", java.io.ByteArrayOutputStream().also { out = it }).let { out.toByteArray() }
        val picture = Pictures.decode(png)
        assertEquals(1, picture.frames)
        assertEquals(picture.first, picture.frame(0))
    }

    private var out = java.io.ByteArrayOutputStream()
}
