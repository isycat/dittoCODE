package ditto.ide.code

import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import kotlin.math.max

/**
 * The vertical scrollbar every long view of a document draws over its right edge (the code view, Markdown's live view
 * and preview), so they look and work alike, the ditto design standard's scrollbar: a lane [WIDTH] wide, a thumb as tall as
 * the view's share of the whole, wider under the pointer, and a tick across the lane at each place marked, as IntelliJ's
 * error stripe and VS Code's overview ruler show them. Sizes are in dp.
 */
object ScrollLane {
    /** The lane's width. */
    const val WIDTH = 12f

    /** The thumb's least height. */
    const val LEAST_THUMB = 28f

    /** The thumb's width at rest, and under the pointer or held. */
    const val THUMB = 6f
    const val THUMB_LIT = 10f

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

    // The interface's own colours, the standard's `outline` and `on-surface-variant`, on dark code and on light: a code
    // theme colours the text alone.
    private val DARK_THUMB = Color(0xFF7E7C96)
    private val DARK_THUMB_LIT = Color(0xFFA9A7C1)
    private val LIGHT_THUMB = Color(0xFF79767F)
    private val LIGHT_THUMB_LIT = Color(0xFF48454F)

    /** How the thumb is lit: at rest, under the pointer, held. */
    const val REST = 0
    const val HOVER = 1
    const val HELD = 2

    /**
     * The least contrast the thumb has with the code's background, at rest, under the pointer and held: WCAG's 3:1 for
     * what a control shows (1.4.11), more as it is lit. On a theme's own background, where that is shown, the colour is
     * brought up to it; one that reaches it is drawn as it is. Measured on the lighter of what lies under it (the caret's
     * line over the code).
     */
    private val LEAST_CONTRAST = floatArrayOf(3f, 4f, 5f)

    /** The thumb's colour lit as [lit] ([REST], [HOVER], [HELD]) over code in [palette], seen against its background. */
    fun thumbColour(palette: EditorPalette, lit: Int): Color {
        val dark = palette.background.luminance() < 0.5f
        val thumb = if (lit == REST) { if (dark) DARK_THUMB else LIGHT_THUMB } else { if (dark) DARK_THUMB_LIT else LIGHT_THUMB_LIT }
        // Against what lies under it that is nearest its own colour: the code's background, or the caret's line, whose
        // highlight runs under the lane.
        val line = palette.caretRow.compositeOver(palette.background)
        val under = if (dark) {
            if (line.luminance() > palette.background.luminance()) line else palette.background
        } else {
            if (line.luminance() < palette.background.luminance()) line else palette.background
        }
        return seen(thumb, under, LEAST_CONTRAST[lit.coerceIn(REST, HELD)])
    }

    /** How Compose's own scrollbars look like it, as what scrolls sideways in a document has: over code in [palette]. */
    fun style(palette: EditorPalette): ScrollbarStyle = ScrollbarStyle(
        minimalHeight = LEAST_THUMB.dp, thickness = THUMB.dp, shape = RoundedCornerShape((THUMB / 2).dp), hoverDurationMillis = 120,
        unhoverColor = thumbColour(palette, REST), hoverColor = thumbColour(palette, HOVER),
    )

    /** [colour] over [background], or that moved toward white on a dark background (black on a light) until it stands out [contrast] to 1. */
    fun seen(colour: Color, background: Color, contrast: Float): Color {
        val over = colour.compositeOver(background)
        if (contrastOf(over, background) >= contrast) return colour
        val toward = if (background.luminance() < 0.5f) Color.White else Color.Black
        var step = 1
        while (step < 50) {
            val mixed = lerp(over, toward, step / 50f)
            if (contrastOf(mixed, background) >= contrast) return mixed
            step++
        }
        return toward
    }

    /** WCAG's contrast ratio of [a] and [b]. */
    fun contrastOf(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (kotlin.math.min(la, lb) + 0.05f)
    }

    /** The thumb, lit as [lit], its top [top] and [height] tall, in a lane whose right edge is [right], over code in [palette]. */
    fun drawThumb(canvas: Canvas, paint: Paint, right: Float, top: Float, height: Float, density: Float, palette: EditorPalette, lit: Int) {
        paint.color = thumbColour(palette, lit).toArgb()
        val half = (if (lit == REST) THUMB else THUMB_LIT) / 2 * density
        val middle = right - WIDTH / 2 * density
        canvas.drawRRect(RRect.makeLTRB(middle - half, top, middle + half, top + height, half), paint)
    }

    /** A tick in [colour] with its top at [top], across a lane whose right edge is [right]. */
    fun drawTick(canvas: Canvas, paint: Paint, right: Float, top: Float, density: Float, colour: Color) {
        paint.color = colour.toArgb()
        canvas.drawRect(Rect.makeLTRB(right - WIDTH * density, top, right, top + 2f * density), paint)
    }
}
