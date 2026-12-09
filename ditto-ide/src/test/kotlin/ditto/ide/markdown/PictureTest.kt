package ditto.ide.markdown

import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An animated picture's frames, each decoded over the one before it: the same pixels as decoded alone, at one frame's cost. */
class PictureTest {
    /** A gif of [frames] frames, [width] by [height], each drawing a few squares over the one before it (so each needs it). */
    private fun gif(frames: Int, width: Int, height: Int): ByteArray {
        val writer = javax.imageio.ImageIO.getImageWritersByFormatName("gif").next()
        val out = java.io.ByteArrayOutputStream()
        val stream = javax.imageio.ImageIO.createImageOutputStream(out)
        writer.output = stream
        writer.prepareWriteSequence(null)
        val random = java.util.Random(7)
        val image = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (frame in 0 until frames) {
            val g = image.createGraphics()
            repeat(40) {
                g.color = java.awt.Color(random.nextInt(0xffffff))
                g.fillRect(random.nextInt(width - 10), random.nextInt(height - 10), 10, 10)
            }
            g.dispose()
            val type = javax.imageio.ImageTypeSpecifier.createFromRenderedImage(image)
            val meta = writer.getDefaultImageMetadata(type, null)
            val root = meta.getAsTree(meta.nativeMetadataFormatName) as javax.imageio.metadata.IIOMetadataNode
            val control = javax.imageio.metadata.IIOMetadataNode("GraphicControlExtension")
            control.setAttribute("disposalMethod", "doNotDispose")
            control.setAttribute("userInputFlag", "FALSE")
            control.setAttribute("transparentColorFlag", "FALSE")
            control.setAttribute("delayTime", "10")
            control.setAttribute("transparentColorIndex", "0")
            root.appendChild(control)
            meta.setFromTree(meta.nativeMetadataFormatName, root)
            writer.writeToSequence(javax.imageio.IIOImage(image, null, meta), null)
        }
        writer.endWriteSequence()
        stream.close()
        return out.toByteArray()
    }

    private fun pixels(bitmap: androidx.compose.ui.graphics.ImageBitmap): IntArray {
        val map = bitmap.toPixelMap()
        return IntArray(map.width * map.height) { map[it % map.width, it / map.width].hashCode() }
    }

    /** Frame [index] of [bytes] as Skia decodes it with nothing before it given: the chain decoded from its start. */
    private fun skiaAlone(bytes: ByteArray, index: Int): androidx.compose.ui.graphics.ImageBitmap {
        val codec = org.jetbrains.skia.Codec.makeFromData(org.jetbrains.skia.Data.makeFromBytes(bytes))
        val bitmap = org.jetbrains.skia.Bitmap().apply { allocPixels(codec.imageInfo) }
        codec.readPixels(bitmap, index)
        return org.jetbrains.skia.Image.makeFromBitmap(bitmap).toComposeImageBitmap()
    }

    @Test
    fun eachFrameIsTheFrameDecodedAloneAndCostsOneFrame() {
        // Larger than the kept frames' budget, so no frame is kept: each is decoded as it is shown.
        val bytes = gif(150, 1000, 600)
        val playing = Pictures.decode(bytes)
        assertEquals(150, playing.frames)
        // Played in order, round twice, as a view shows it: the second time round as the first.
        val costs = LongArray(playing.frames)
        repeat(2) { round ->
            for (index in 1 until playing.frames) {
                val start = System.nanoTime()
                val frame = playing.frame(index)
                if (round == 1) costs[index] = System.nanoTime() - start
                if (round == 1 && index % 37 == 0) assertTrue(pixels(frame).contentEquals(pixels(skiaAlone(bytes, index))), "frame $index as Skia decodes it alone")
            }
        }
        // Frame 149 alone decodes the whole chain once; playing, it costs about what frame 2 does.
        val last = costs.takeLast(20).average()
        val early = costs.slice(1..20).average()
        println("picture: frames 1-20 ${early / 1e6} ms each, frames 130-149 ${last / 1e6} ms each")
        assertTrue(last < early * 4 + 2_000_000, "later frames cost no more than early ones: ${last / 1e6} ms against ${early / 1e6} ms")
        playing.release()
    }
}
