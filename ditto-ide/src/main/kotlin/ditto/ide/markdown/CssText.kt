package ditto.ide.markdown

import androidx.compose.ui.text.style.LineHeightStyle
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Text placed in its line as Chromium places it, so rendered Markdown stands where VS Code's preview has it to the
 * pixel: a font's ascent and descent rounded to whole pixels, and of the line's extra height, the half above the text
 * rounded down (Blink's half-leading). Compose spreads the extra evenly with the font's exact metrics, which sets text
 * a pixel lower; [lineHeightStyle] gives it the share above that lands the baseline where Chromium's does.
 */
internal object CssText {
    /** A font's ascent and descent at a size, exact and as Chromium rounds them, in pixels. */
    class Metrics(val ascent: Float, val descent: Float) {
        val roundedAscent: Int = ascent.roundToInt()
        val roundedDescent: Int = descent.roundToInt()

        /** Where the baseline stands in a line [lineHeight] tall, from its top. */
        fun baseline(lineHeight: Float): Float = floor((lineHeight - (roundedAscent + roundedDescent)) / 2f) + roundedAscent

        /** How far a line [lineHeight] tall reaches below its baseline. */
        fun below(lineHeight: Float): Float = lineHeight - baseline(lineHeight)
    }

    /** [pixels] as Blink keeps a length, in 64ths of a pixel (LayoutUnit), the fraction beyond dropped. */
    fun unit(pixels: Float): Float = floor(pixels * 64f) / 64f

    private val metrics = ConcurrentHashMap<Pair<String, Float>, Metrics>()

    /** [family]'s metrics at [size] pixels, the system's default face where it has no such family. */
    fun metrics(family: String, size: Float): Metrics = metrics.getOrPut(family to size) {
        val typeface = FontMgr.default.matchFamilyStyle(family, FontStyle.NORMAL) ?: FontMgr.default.legacyMakeTypeface("", FontStyle.NORMAL)
        val font = Font(typeface, size).metrics
        Metrics(-font.ascent, font.descent)
    }

    /** How a line [lineHeight] tall of [family] at [size] shares its extra height, so its baseline is Chromium's. */
    fun lineHeightStyle(family: String, size: Float, lineHeight: Float): LineHeightStyle {
        val m = metrics(family, size)
        val leading = lineHeight - (m.ascent + m.descent)
        val above = m.baseline(lineHeight) - m.ascent
        val ratio = if (leading == 0f) 0.5f else (above / leading).coerceIn(0f, 1f)
        return LineHeightStyle(LineHeightStyle.Alignment(ratio), LineHeightStyle.Trim.None)
    }
}
