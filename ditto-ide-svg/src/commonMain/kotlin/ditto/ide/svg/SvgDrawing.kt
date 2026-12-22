package ditto.ide.svg

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import ditto.ide.library.ParserLibrary
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import toolkit.text.loc

/** What [drawSvg] made of an SVG. */
internal sealed interface SvgDrawing {
    /** The picture, and the size the SVG says it is, in its own pixels. */
    class Drawn(val picture: ImageBitmap, val width: Float, val height: Float) : SvgDrawing

    class Failed(val message: String) : SvgDrawing
}

/**
 * [text] drawn to fit [width] by [height] CSS pixels and never larger than it is, [density] device pixels to each, the
 * files it names read from [directory]. Off the interface's thread: a large one takes a while.
 */
internal fun drawSvg(text: String, directory: String?, width: Float, height: Float, density: Float): SvgDrawing {
    val answer = ParserLibrary.drawSvg(text.encodeToByteArray(), directory?.encodeToByteArray(), width, height, density)
        ?: return SvgDrawing.Failed("The image could not be drawn".loc)
    if (answer[0] != '0'.code.toByte()) return SvgDrawing.Failed(answer.decodeToString(1))
    fun int(at: Int): Int = (0..3).fold(0) { value, byte -> value or ((answer[at + byte].toInt() and 0xff) shl (byte * 8)) }
    val across = int(9)
    val down = int(13)
    val info = ImageInfo(across, down, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
    val image = Image.makeRaster(info, answer.copyOfRange(HEADER, answer.size), across * 4)
    return SvgDrawing.Drawn(image.toComposeImageBitmap(), Float.fromBits(int(1)), Float.fromBits(int(5)))
}

/** The bytes before the pixels. */
private const val HEADER = 17
