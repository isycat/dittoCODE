package ditto.ide.code

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import kotlin.math.max

/**
 * The vertical scrollbar every long view of a document draws over its right edge (the code view, Markdown's live view
 * and preview), so they look and work alike: a lane [WIDTH] wide, a thumb as tall as the view's share of the whole, and a
 * tick at each place marked, as IntelliJ's error stripe and VS Code's overview ruler show them. Sizes are in dp.
 */
object ScrollLane {
    /** The lane's width. */
    const val WIDTH = 12f

    /** The thumb's least height. */
    const val LEAST_THUMB = 20f

    /** How far round a tick a point is on it, above and below its top. */
    const val TICK_REACH_ABOVE = 3f
    const val TICK_REACH_BELOW = 5f

    /**
     * The thumb's top and height in a view [view] tall that shows from [scrolled] of everything that scrolls, [total]
     * tall, [view] of it at a time.
     */
    fun thumb(view: Float, total: Float, scrolled: Float, density: Float): Pair<Float, Float> {
        val height = max(LEAST_THUMB * density, view * view / total)
        return (scrolled / (total - view)) * (view - height) to height
    }

    /** Where a thumb [height] tall, grabbed [grab] below its top, puts the view as the pointer is at [y]: 0 the top, 1 the end. */
    fun fractionAt(y: Float, grab: Float, view: Float, height: Float): Float =
        ((y - grab) / (view - height).coerceAtLeast(1f)).coerceIn(0f, 1f)

    /** The top of the tick for what lies [fraction] of the way down the document, in a view [view] tall. */
    fun tickTop(fraction: Float, view: Float, density: Float): Float = fraction * (view - 2f * density)

    /** Whether the point at [y] is on the tick whose top is [top]. */
    fun onTick(y: Float, top: Float, density: Float): Boolean = y >= top - TICK_REACH_ABOVE * density && y <= top + TICK_REACH_BELOW * density

    // VS Code's scrollbarSlider defaults, dark and light: at rest, under the pointer, held.
    val DARK_THUMB = Color(0x66797979)
    val DARK_THUMB_HOVER = Color(0xB3646464)
    val DARK_THUMB_ACTIVE = Color(0x66BFBFBF)
    val LIGHT_THUMB = Color(0x66646464)
    val LIGHT_THUMB_HOVER = Color(0xB3646464)
    val LIGHT_THUMB_ACTIVE = Color(0x99000000)

    /** How the thumb is lit: at rest, under the pointer, held. */
    const val REST = 0
    const val HOVER = 1
    const val HELD = 2

    /** The thumb's colour lit as [lit] ([REST], [HOVER], [HELD]) in [palette]. */
    fun thumbColour(palette: EditorPalette, lit: Int): Color = when (lit) {
        HELD -> palette.scrollThumbActive
        HOVER -> palette.scrollThumbHover
        else -> palette.scrollThumb
    }

    /** The thumb, its top [top] and [height] tall, in a lane whose right edge is [right], in [colour]. */
    fun drawThumb(canvas: Canvas, paint: Paint, right: Float, top: Float, height: Float, density: Float, colour: Color) {
        paint.color = colour.toArgb()
        val x = right - WIDTH * density
        canvas.drawRRect(RRect.makeLTRB(x + 2f * density, top, right - 2f * density, top + height, 3f * density), paint)
    }

    /** A tick in [colour] with its top at [top], in a lane whose right edge is [right]. */
    fun drawTick(canvas: Canvas, paint: Paint, right: Float, top: Float, density: Float, colour: Color) {
        paint.color = colour.toArgb()
        val x = right - WIDTH * density
        canvas.drawRect(Rect.makeLTRB(x + 3f * density, top, right - 3f * density, top + 2f * density), paint)
    }
}
