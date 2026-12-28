package ditto.ide.markdown

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.isSpecified
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Typeface
import ditto.ide.code.SharedMap
import ditto.ide.code.Unicode
import ditto.ide.code.appendCodePointOf
import ditto.ide.code.codePointAt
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
    class Metrics(val ascent: Float, val descent: Float, val xHeight: Float, val space: Float, val leading: Float = 0f, val underline: Float = 1f) {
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
            match?.familyName.equals(name, ignoreCase = true).also { if (it) faces.getOrPut(name) { Face(match) } }
        }
    }

    /**
     * The monospaced family where none of a list is installed: the system's `monospace`, and where it names none (a
     * browser's page has no system fonts), the first the IDE carries, so code is never set in a proportional font.
     */
    fun monospace(): String = generics.getOrPut("monospace") {
        FontMgr.default.matchFamilyStyle("monospace", FontStyle.NORMAL)?.familyName
            ?: ditto.ide.code.CodeFaces.find(emptyList()).family.ifEmpty { generic("") }
    }

    /** The family the system sets for a CSS generic family, `sans-serif` or `monospace`, as a browser asks for it. */
    fun generic(name: String): String = generics.getOrPut(name) {
        (FontMgr.default.matchFamilyStyle(name, FontStyle.NORMAL) ?: FontMgr.default.legacyMakeTypeface("", FontStyle.NORMAL))?.familyName ?: name
    }

    // Asked of the system once a family, as a browser's font cache does: a match is a search of every font the system
    // has, milliseconds each, and every Markdown view asks for its look's families as it opens.
    private val has = SharedMap<String, Boolean>()
    private val generics = SharedMap<String, String>()

    private class Face(val typeface: Typeface?)
    private val faces = SharedMap<String, Face>()
    private val metrics = SharedMap<Pair<String, Float>, Metrics>()

    /** [family]'s regular face, the system's default face where it has no such family; matched once a family. */
    fun face(family: String): Typeface? = faces.getOrPut(family) {
        Face(FontMgr.default.matchFamilyStyle(family, FontStyle.NORMAL)
            ?: ditto.ide.code.BundledFonts.manager(family)?.matchFamilyStyle(family, FontStyle.NORMAL)
            ?: FontMgr.default.legacyMakeTypeface("", FontStyle.NORMAL))
    }.typeface

    /** [family]'s metrics at [size] pixels, the system's default face where it has no such family. */
    fun metrics(family: String, size: Float): Metrics = metrics.getOrPut(family to size) {
        val font = Font(face(family), size)
        val metrics = font.metrics
        Metrics(-metrics.ascent, metrics.descent, metrics.xHeight, font.measureTextWidth(" "), metrics.leading, metrics.underlineThickness ?: (size / 16f))
    }

    /**
     * The pixel row, from the top of a line Compose lays out with no line height of its own, its glyphs stand on: the
     * line of [text] from [start] to [end] in [style], [families] naming its fonts, [placeholders] its inline objects,
     * [scale] device pixels to a CSS pixel. Skia draws a line's glyphs its runs' greatest ascent and half leading
     * (raised by a run's baseline shift) below its top, and each glyph snaps to the whole pixel nearest that; the
     * baseline Compose reports is figured from the line's height rounded to whole pixels and lies up to a pixel away.
     * A character none of its run's font has is set in the system's fallback for it, as Skia picks it.
     */
    fun glyphBaseline(
        text: AnnotatedString, start: Int, end: Int, style: TextStyle, families: Map<FontFamily, String>,
        placeholders: List<AnnotatedString.Range<*>>, scale: Float,
    ): Int {
        val baseName = style.fontFamily?.let(families::get) ?: generic(SANS_SERIF)
        val baseSize = style.fontSize.value
        val baseShift = style.baselineShift?.multiplier ?: 0f

        var hasRelevantSpan = false
        for (span in text.spanStyles) {
            if (span.start < end && span.end > start && (span.item.fontFamily != null || span.item.fontSize.isSpecified || span.item.baselineShift != null)) {
                hasRelevantSpan = true
                break
            }
        }
        var hasPlaceholder = false
        for (p in placeholders) {
            if (p.start < end && p.end > start) {
                hasPlaceholder = true
                break
            }
        }
        // Fast path: plain line with no font/size/baseline spans and no inline objects.
        if (!hasRelevantSpan && !hasPlaceholder) {
            val px = baseSize * scale
            var above = metrics(baseName, px).let { it.ascent + it.leading / 2f } + baseShift * px
            val raw = text.text
            var own: Typeface? = null
            var ownLoaded = false
            var i = start
            while (i < end) {
                val ch = raw[i]
                if (ch.code < 0x80) {
                    i++
                    continue
                }
                val c = codePointAt(raw, i)
                i += if (c > 0xFFFF) 2 else 1
                if ((Unicode.isSpaceOrControl(c) && c !in 0x80..0x9F) || Unicode.isFormat(c)) continue
                if (!ownLoaded) {
                    own = face(baseName)
                    ownLoaded = true
                }
                if (own != null && own.getUTF32Glyph(c) != 0.toShort()) continue
                val fallback = fallback(baseName, c) ?: continue
                above = maxOf(above, metrics(fallback, px).let { it.ascent + it.leading / 2f } + baseShift * px)
            }
            return above.roundToInt()
        }

        val spans = if (!hasRelevantSpan) emptyList() else text.spanStyles.filter { it.start < end && it.end > start && (it.item.fontFamily != null || it.item.fontSize.isSpecified || it.item.baselineShift != null) }
        val cuts = if (spans.isEmpty()) listOf(start, end) else (listOf(start, end) + spans.flatMap { listOf(it.start.coerceIn(start, end), it.end.coerceIn(start, end)) }).distinct().sorted()
        var above = Float.NEGATIVE_INFINITY
        var from = start
        for (to in cuts) {
            if (to <= from) continue
            var name = baseName
            var size = baseSize
            var shift = baseShift
            for (span in spans) if (span.start <= from && span.end >= to) {
                span.item.fontFamily?.let { name = families[it] ?: name }
                val spanSize = span.item.fontSize
                if (spanSize.isSp) size = spanSize.value else if (spanSize.isEm) size *= spanSize.value
                span.item.baselineShift?.let { shift = it.multiplier }
            }
            val px = size * scale
            val own = face(name)
            var held = false
            var i = from
            while (i < to) {
                val c = codePointAt(text, i)
                val at = i
                i += if (c > 0xFFFF) 2 else 1
                // An inline object is a placeholder, no glyph of the run's; one aligned to the text (inline code's
                // padding, in the line's own font where code's is another) still has the run's font's room, as Skia sets it.
                val placeholder = if (!hasPlaceholder) null else placeholders.firstOrNull { at >= it.start && at < it.end }
                if (placeholder != null) {
                    val align = (placeholder.item as? androidx.compose.ui.text.Placeholder)?.placeholderVerticalAlign
                    if (align == androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter || align == androidx.compose.ui.text.PlaceholderVerticalAlign.TextTop) held = true
                    continue
                }
                held = true
                // ASCII is in every font; only characters beyond a run's font can raise the line.
                if (c < 0x80 || (Unicode.isSpaceOrControl(c) && c !in 0x80..0x9F) || Unicode.isFormat(c)) continue
                if (own != null && own.getUTF32Glyph(c) != 0.toShort()) continue
                val fallback = fallback(name, c) ?: continue
                above = maxOf(above, metrics(fallback, px).let { it.ascent + it.leading / 2f } + shift * px)
            }
            if (held) above = maxOf(above, metrics(name, px).let { it.ascent + it.leading / 2f } + shift * px)
            from = to
        }
        if (above == Float.NEGATIVE_INFINITY) above = metrics(baseName, baseSize * scale).let { it.ascent + it.leading / 2f }
        return above.roundToInt()
    }

    private const val SANS_SERIF = "sans-serif"

    private val fallbacks = SharedMap<Pair<String, Int>, String>()

    /** The family Skia falls back to for [codePoint] in a line of [family], as its paragraphs ask the system. */
    private fun fallback(family: String, codePoint: Int): String? = fallbacks.getOrPut(family to codePoint) {
        val tag = androidx.compose.ui.text.intl.Locale.current.toLanguageTag()
        FontMgr.default.matchFamilyStyleCharacter(family, FontStyle.NORMAL, arrayOf(tag), codePoint)?.also { faces.getOrPut(it.familyName) { _ -> Face(it) } }?.familyName ?: ""
    }.ifEmpty { null }

    /** How a line [lineHeight] tall of [family] at [size] shares its extra height, so its baseline is Chromium's. */
    fun lineHeightStyle(family: String, size: Float, lineHeight: Float): LineHeightStyle {
        val m = metrics(family, size)
        val leading = lineHeight - (m.ascent + m.descent)
        val above = m.baseline(lineHeight) - m.ascent
        val ratio = if (leading == 0f) 0.5f else (above / leading).coerceIn(0f, 1f)
        return LineHeightStyle(LineHeightStyle.Alignment(ratio), LineHeightStyle.Trim.None)
    }
}
