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
        return glyphBaseline(text, start, end, style, families, placeholders, scale, prefilteredSpans = null, baseAbove = Float.NaN)
    }

    /**
     * Batch version of [glyphBaseline] across ordered [lines], pre-filtering relevant spans and computing base font
     * metrics once for the whole paragraph instead of scanning all spans and placeholders on every line.
     * When [maxHeights] is provided, writes an upper bound (in device pixels) on each uncached line's Skia single-line height.
     */
    fun glyphBaselines(
        text: AnnotatedString,
        lines: List<Pair<Int, Int>>,
        known: Array<LaidLines.Drawn?>,
        style: TextStyle,
        families: Map<FontFamily, String>,
        placeholders: List<AnnotatedString.Range<*>>,
        scale: Float,
        maxHeights: IntArray? = null,
    ): IntArray {
        val out = IntArray(lines.size)
        val baseName = style.fontFamily?.let(families::get) ?: generic(SANS_SERIF)
        val baseSize = style.fontSize.value
        val baseShift = style.baselineShift?.multiplier ?: 0f
        val px = baseSize * scale
        val baseMetrics = metrics(baseName, px)
        val baseAbove = baseMetrics.ascent + baseMetrics.leading / 2f + baseShift * px
        val baseHeight = kotlin.math.ceil((baseMetrics.ascent + baseMetrics.descent + baseMetrics.leading).toDouble()).toInt() + 2
        val relevant = if (text.spanStyles.isEmpty()) emptyList() else text.spanStyles.filter {
            it.item.fontFamily != null || it.item.fontSize.isSpecified || it.item.baselineShift != null
        }
        val raw = text.text
        var own: Typeface? = null
        var ownLoaded = false
        var pStart = 0
        for (i in lines.indices) {
            val cached = known[i]
            if (cached != null) {
                out[i] = cached.first
                maxHeights?.set(i, cached.layout?.size?.height ?: Int.MAX_VALUE)
                continue
            }
            val (start, end) = lines[i]
            if (relevant.isEmpty() && placeholders.isEmpty()) {
                var above = baseAbove
                var maxH = baseHeight
                var idx = start
                while (idx < end) {
                    val ch = raw[idx]
                    if (ch.code < 0x80) {
                        idx++
                        continue
                    }
                    val c = codePointAt(raw, idx)
                    idx += if (c > 0xFFFF) 2 else 1
                    if ((Unicode.isSpaceOrControl(c) && c !in 0x80..0x9F) || Unicode.isFormat(c)) continue
                    if (!ownLoaded) {
                        own = face(baseName)
                        ownLoaded = true
                    }
                    if (own != null && own.getUTF32Glyph(c) != 0.toShort()) continue
                    val fallback = fallback(baseName, c) ?: continue
                    val fm = metrics(fallback, px)
                    above = maxOf(above, fm.ascent + fm.leading / 2f + baseShift * px)
                    maxH = maxOf(maxH, kotlin.math.ceil((fm.ascent + fm.descent + fm.leading).toDouble()).toInt() + 2)
                }
                out[i] = above.roundToInt()
                maxHeights?.set(i, maxH)
                continue
            }
            while (pStart < placeholders.size && placeholders[pStart].end <= start) pStart++
            var pEnd = pStart
            while (pEnd < placeholders.size && placeholders[pEnd].start < end) pEnd++
            val linePlaceholders = if (pStart == pEnd) emptyList() else placeholders.subList(pStart, pEnd)
            val hBox = if (maxHeights != null) IntArray(1) { baseHeight } else null
            out[i] = glyphBaseline(text, start, end, style, families, linePlaceholders, scale, prefilteredSpans = relevant, baseAbove = baseAbove, maxHeightOut = hBox)
            if (maxHeights != null && hBox != null) maxHeights[i] = hBox[0]
        }
        return out
    }

    private fun glyphBaseline(
        text: AnnotatedString, start: Int, end: Int, style: TextStyle, families: Map<FontFamily, String>,
        placeholders: List<AnnotatedString.Range<*>>, scale: Float,
        prefilteredSpans: List<AnnotatedString.Range<androidx.compose.ui.text.SpanStyle>>?,
        baseAbove: Float,
        maxHeightOut: IntArray? = null,
    ): Int {
        val baseName = style.fontFamily?.let(families::get) ?: generic(SANS_SERIF)
        val baseSize = style.fontSize.value
        val baseShift = style.baselineShift?.multiplier ?: 0f

        val spanSource = prefilteredSpans ?: text.spanStyles
        var hasRelevantSpan = false
        for (span in spanSource) {
            if (span.start < end && span.end > start && (prefilteredSpans != null || span.item.fontFamily != null || span.item.fontSize.isSpecified || span.item.baselineShift != null)) {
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
            var above = if (baseAbove.isNaN()) metrics(baseName, px).let { it.ascent + it.leading / 2f } + baseShift * px else baseAbove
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
                val fm = metrics(fallback, px)
                above = maxOf(above, fm.ascent + fm.leading / 2f + baseShift * px)
                if (maxHeightOut != null) maxHeightOut[0] = maxOf(maxHeightOut[0], kotlin.math.ceil((fm.ascent + fm.descent + fm.leading).toDouble()).toInt() + 2)
            }
            return above.roundToInt()
        }

        val spans = if (!hasRelevantSpan) emptyList() else spanSource.filter { it.start < end && it.end > start && (prefilteredSpans != null || it.item.fontFamily != null || it.item.fontSize.isSpecified || it.item.baselineShift != null) }
        val linePlaceholders = if (!hasPlaceholder) emptyList() else placeholders.filter { it.start < end && it.end > start }
        val cuts = if (spans.isEmpty()) listOf(start, end) else (listOf(start, end) + spans.flatMap { listOf(it.start.coerceIn(start, end), it.end.coerceIn(start, end)) }).distinct().sorted()
        var above = Float.NEGATIVE_INFINITY
        var maxAscent = 0f
        var maxDescent = 0f
        var maxLeading = 0f
        fun recordHeight(m: Metrics, shiftPx: Float) {
            if (maxHeightOut == null) return
            val shiftAbs = kotlin.math.abs(shiftPx)
            maxAscent = maxOf(maxAscent, m.ascent + shiftAbs)
            maxDescent = maxOf(maxDescent, m.descent + shiftAbs)
            maxLeading = maxOf(maxLeading, m.leading)
        }
        var from = start
        var pIndex = 0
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
            var own: Typeface? = null
            var ownLoaded = false
            var held = false
            var i = from
            val raw = text.text
            while (i < to) {
                val at = i
                val ch = raw[i]
                val c = if (ch.code < 0x80) {
                    i++
                    ch.code
                } else {
                    val cp = codePointAt(raw, i)
                    i += if (cp > 0xFFFF) 2 else 1
                    cp
                }
                // An inline object is a placeholder, no glyph of the run's; one aligned to the text (inline code's
                // padding, in the line's own font where code's is another) still has the run's font's room, as Skia sets it.
                while (pIndex < linePlaceholders.size && linePlaceholders[pIndex].end <= at) pIndex++
                val placeholder = if (pIndex < linePlaceholders.size && at >= linePlaceholders[pIndex].start && at < linePlaceholders[pIndex].end) linePlaceholders[pIndex] else null
                if (placeholder != null) {
                    val ph = placeholder.item as? androidx.compose.ui.text.Placeholder
                    val align = ph?.placeholderVerticalAlign
                    if (align == androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter || align == androidx.compose.ui.text.PlaceholderVerticalAlign.TextTop) held = true
                    if (maxHeightOut != null && ph != null && ph.height.isSp) {
                        maxHeightOut[0] = maxOf(maxHeightOut[0], kotlin.math.ceil((ph.height.value * scale).toDouble()).toInt() + 2)
                    }
                    continue
                }
                held = true
                // ASCII is in every font; only characters beyond a run's font can raise the line.
                if (c < 0x80 || (Unicode.isSpaceOrControl(c) && c !in 0x80..0x9F) || Unicode.isFormat(c)) continue
                if (!ownLoaded) {
                    own = face(name)
                    ownLoaded = true
                }
                if (own != null && own.getUTF32Glyph(c) != 0.toShort()) continue
                val fallback = fallback(name, c) ?: continue
                val fm = metrics(fallback, px)
                above = maxOf(above, fm.ascent + fm.leading / 2f + shift * px)
                recordHeight(fm, shift * px)
            }
            if (held) {
                val m = metrics(name, px)
                above = maxOf(above, if (name == baseName && size == baseSize && shift == baseShift && !baseAbove.isNaN()) baseAbove else m.ascent + m.leading / 2f + shift * px)
                recordHeight(m, shift * px)
            }
            from = to
        }
        if (maxHeightOut != null && (maxAscent > 0f || maxDescent > 0f)) {
            maxHeightOut[0] = maxOf(maxHeightOut[0], kotlin.math.ceil((maxAscent + maxDescent + maxLeading).toDouble()).toInt() + 2)
        }
        if (above == Float.NEGATIVE_INFINITY) above = if (baseAbove.isNaN()) metrics(baseName, baseSize * scale).let { it.ascent + it.leading / 2f } else baseAbove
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
