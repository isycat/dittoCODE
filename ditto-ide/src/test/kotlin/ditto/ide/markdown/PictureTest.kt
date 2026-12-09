package ditto.ide.markdown

import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An animated picture's frames, each decoded over the one before it: the same pixels as decoded alone, at one frame's cost. */
class PictureTest {
    /**
     * A gif of [frames] frames, [width] by [height]: the first whole, each later one a part of the picture with a few
     * squares drawn over it, left over the frame before it (so each needs it, as an animation's frames usually do).
     */
    private fun gif(frames: Int, width: Int, height: Int): ByteArray {
        val writer = javax.imageio.ImageIO.getImageWritersByFormatName("gif").next()
        val out = java.io.ByteArrayOutputStream()
        val stream = javax.imageio.ImageIO.createImageOutputStream(out)
        writer.output = stream
        writer.prepareWriteSequence(null)
        val random = java.util.Random(7)
        val image = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (frame in 0 until frames) {
            val partWidth = if (frame == 0) width else width / 4
            val partHeight = if (frame == 0) height else height / 4
            val left = random.nextInt(width - partWidth + 1)
            val top = random.nextInt(height - partHeight + 1)
            val g = image.createGraphics()
            repeat(40) {
                g.color = java.awt.Color(random.nextInt(0xffffff))
                g.fillRect(left + random.nextInt(partWidth - 10), top + random.nextInt(partHeight - 10), 10, 10)
            }
            g.dispose()
            val part = java.awt.image.BufferedImage(partWidth, partHeight, java.awt.image.BufferedImage.TYPE_INT_RGB)
            part.createGraphics().apply { drawImage(image.getSubimage(left, top, partWidth, partHeight), 0, 0, null); dispose() }
            val type = javax.imageio.ImageTypeSpecifier.createFromRenderedImage(part)
            val meta = writer.getDefaultImageMetadata(type, null)
            val root = meta.getAsTree(meta.nativeMetadataFormatName) as javax.imageio.metadata.IIOMetadataNode
            val descriptor = root.getElementsByTagName("ImageDescriptor").item(0) as javax.imageio.metadata.IIOMetadataNode
            descriptor.setAttribute("imageLeftPosition", left.toString())
            descriptor.setAttribute("imageTopPosition", top.toString())
            val control = javax.imageio.metadata.IIOMetadataNode("GraphicControlExtension")
            control.setAttribute("disposalMethod", "doNotDispose")
            control.setAttribute("userInputFlag", "FALSE")
            control.setAttribute("transparentColorFlag", "FALSE")
            control.setAttribute("delayTime", "10")
            control.setAttribute("transparentColorIndex", "0")
            root.appendChild(control)
            meta.setFromTree(meta.nativeMetadataFormatName, root)
            writer.writeToSequence(javax.imageio.IIOImage(part, null, meta), null)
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
        // Every frame after the first is drawn over the one before it, so decoded alone each costs its whole chain.
        val required = org.jetbrains.skia.Codec.makeFromData(org.jetbrains.skia.Data.makeFromBytes(bytes)).framesInfo
        for (index in 1 until playing.frames) assertEquals(index - 1, required[index].requiredFrame, "frame $index is drawn over frame ${index - 1}")
        // Played in order, round twice, as a view shows it: the second time round as the first. Each frame costs one
        // frame decoded, counted, not timed; frame 1 costs two each round, as the loop's jump back decodes frame 0 again.
        repeat(2) { round ->
            for (index in 1 until playing.frames) {
                val before = playing.decoded
                val frame = playing.frame(index)
                assertEquals(if (index == 1) 2 else 1, playing.decoded - before, "frames decoded for frame $index, round ${round + 1}")
                if (round == 1 && index % 37 == 0) assertTrue(pixels(frame).contentEquals(pixels(skiaAlone(bytes, index))), "frame $index as Skia decodes it alone")
            }
        }
        // Asked for alone, frame 149 decodes the whole chain once.
        val alone = Pictures.decode(bytes)
        alone.frame(149)
        assertEquals(150, alone.decoded, "frames decoded for frame 149 alone")
        alone.release()
        playing.release()
    }
}
