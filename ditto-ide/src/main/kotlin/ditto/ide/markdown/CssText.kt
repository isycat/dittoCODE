package ditto.ide.markdown

import androidx.compose.ui.text.style.LineHeightStyle
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Typeface
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Text placed in its line as Chromium places it, so rendered Markdown stands where GitHub's page in Chromium has
 * it to the pixel: a font's ascent and descent rounded to whole pixels, and of the line's extra height, the half above the text
 * rounded down (Blink's half-leading). Compose spreads the extra evenly with the font's exact metrics, which sets text
 * a pixel lower; [lineHeightStyle] gives it the share above that lands the baseline where Chromium's does.
 */
internal object CssText {
    /**
     * A font's ascent and descent at a size, exact and as Chromium rounds them, its x-height and the width of its
     * space, in pixels.
     */
    class Metrics(val ascent: Float, val descent: Float, val xHeight: Float, val space: Float) {
        val roundedAscent: Int = ascent.roundToInt()
        val roundedDescent: Int = descent.roundToInt()

        /** Where the baseline stands in a line [lineHeight] tall, from its top. */
        fun baseline(lineHeight: Float): Float = floor((lineHeight - (roundedAscent + roundedDescent)) / 2f) + roundedAscent

        /** How far a line [lineHeight] tall reaches below its baseline. */
        fun below(lineHeight: Float): Float = lineHeight - baseline(lineHeight)
    }

    /** [pixels] as Blink keeps a length, in 64ths of a pixel (LayoutUnit), the fraction beyond dropped. */
    fun unit(pixels: Float): Float = floor(pixels * 64f) / 64f

    /**
     * The first of [families] the system has, as a browser takes the first font of a list it has; null where it has
     * none. A family the system only substitutes another for does not count, as it does not in a browser.
     */
    fun installed(families: List<String>): String? = families.firstOrNull { name ->
        has.getOrPut(name) {
            val match = FontMgr.default.matchFamilyStyle(name, FontStyle.NORMAL)
            match?.familyName.equals(name, ignoreCase = true).also { if (it) faces.putIfAbsent(name, Face(match)) }
        }
    }

    /** The family the system sets for a CSS generic family, `sans-serif` or `monospace`, as a browser asks for it. */
    fun generic(name: String): String = generics.getOrPut(name) {
        (FontMgr.default.matchFamilyStyle(name, FontStyle.NORMAL) ?: FontMgr.default.legacyMakeTypeface("", FontStyle.NORMAL))?.familyName ?: name
    }

    // Asked of the system once a family, as a browser's font cache does: a match is a search of every font the system
    // has, milliseconds each, and every Markdown view asks for its look's families as it opens.
    private val has = ConcurrentHashMap<String, Boolean>()
    private val generics = ConcurrentHashMap<String, String>()

    private class Face(val typeface: Typeface?)
    private val faces = ConcurrentHashMap<String, Face>()
    private val metrics = ConcurrentHashMap<Pair<String, Float>, Metrics>()

    /** [family]'s regular face, the system's default face where it has no such family; matched once a family. */
    fun face(family: String): Typeface? = faces.getOrPut(family) {
        Face(FontMgr.default.matchFamilyStyle(family, FontStyle.NORMAL) ?: FontMgr.default.legacyMakeTypeface("", FontStyle.NORMAL))
    }.typeface

    /** [family]'s metrics at [size] pixels, the system's default face where it has no such family. */
    fun metrics(family: String, size: Float): Metrics = metrics.getOrPut(family to size) {
        val font = Font(face(family), size)
        val metrics = font.metrics
        Metrics(-metrics.ascent, metrics.descent, metrics.xHeight, font.measureTextWidth(" "))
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
