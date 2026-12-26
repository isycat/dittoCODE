package ditto.ide.svg

import androidx.compose.ui.graphics.ImageBitmap

/** What [drawSvg] made of an SVG. */
internal sealed interface SvgDrawing {
    /** The picture, and the size the SVG says it is, in its own pixels. */
    class Drawn(val picture: ImageBitmap, val width: Float, val height: Float) : SvgDrawing

    class Failed(val message: String) : SvgDrawing
}

/**
 * [text] drawn to fit [width] by [height] CSS pixels and never larger than it is, [density] device pixels to each, the
 * files it names read from [directory]: by resvg on the desktop, by the browser itself in a page. Off the interface's
 * thread where there is another: a large one takes a while.
 */
internal expect suspend fun drawSvg(text: String, directory: String?, width: Float, height: Float, density: Float): SvgDrawing
