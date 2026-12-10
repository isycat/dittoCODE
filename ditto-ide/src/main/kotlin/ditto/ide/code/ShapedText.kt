package ditto.ide.code

import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Point
import org.jetbrains.skia.TextBlob
import org.jetbrains.skia.TextBlobBuilder
import org.jetbrains.skia.shaper.BidiRun
import org.jetbrains.skia.shaper.FontRun
import org.jetbrains.skia.shaper.LanguageRun
import org.jetbrains.skia.shaper.RunHandler
import org.jetbrains.skia.shaper.RunInfo
import org.jetbrains.skia.shaper.ScriptRun
import org.jetbrains.skia.shaper.Shaper
import org.jetbrains.skia.shaper.ShapingOptions
import kotlin.concurrent.withLock

/**
 * A span of code shaped once: its glyphs as a blob drawn from its baseline, how wide it is, and where each of its
 * characters begins ([edges], one more than it has characters, the last its end).
 */
class ShapedText internal constructor(
    val blob: TextBlob?, val width: Float, private val edges: FloatArray,
    /** Where it was shaped with cuts ([CodeShaper.shape]): the glyphs of each part between them, in place, instead of [blob]. */
    val parts: Array<TextBlob?>? = null,
    /** How many glyphs and characters were gone over to place it: in step with its length, as a test counts it. */
    internal val work: Int = 0,
) : AutoCloseable {
    /** How far across [offset] (in UTF-16 units) begins. */
    fun coordAt(offset: Int): Float = edges[offset.coerceIn(0, edges.size - 1)]

    /** The offset whose edge is nearest [x], as a click there puts the caret. */
    fun offsetAt(x: Float): Int {
        var best = 0
        var nearest = Float.MAX_VALUE
        for (i in edges.indices) {
            val d = kotlin.math.abs(edges[i] - x)
            if (d < nearest) {
                nearest = d
                best = i
            }
        }
        return best
    }

    override fun close() {
        blob?.close()
        parts?.forEach { it?.close() }
    }
}

/** Shaping asked of faces already closed: work that outlived its view, which stops on it. */
class FacesClosedException : IllegalStateException("the code faces are closed")

/**
 * Shapes code with HarfBuzz through one [Shaper] kept for its faces, giving it the runs it would otherwise find itself:
 * which font draws each character (the face, or the system's fallback for one it lacks), the text's direction and its
 * scripts. Skia's own run finding, as `TextLine.make` and `Shaper.shapeLine` use it, makes the platform's font manager
 * anew for every call: on Linux that reloads fontconfig's whole configuration, about 4 ms a call, so a view of code
 * shaped span by span took seconds to open. Given its runs, a span shapes in tens of microseconds.
 */
internal class CodeShaper : AutoCloseable {
    private val manager = FontMgr.default
    private val shaper = Shaper.makeShapeDontWrapOrReorder(manager)
    private val language = java.util.Locale.getDefault().toLanguageTag()

    /** The font standing in for a face lacking a character, by the face and the fallback's typeface. */
    private val fallbacks = HashMap<Pair<Font, Int>, Font>()

    /** One thread at a time, in the order they asked: the view never waits behind a long line's thread for more than a span. */
    private val lock = java.util.concurrent.locks.ReentrantLock(true)

    /**
     * [text] shaped in [font] with [options], whole; given [cuts] (offsets in it, in order), its glyphs are kept apart
     * by the part they draw, each between two cuts, so each part can be drawn in a colour of its own while the text is
     * shaped as one.
     */
    fun shape(text: String, font: Font, options: ShapingOptions, cuts: IntArray? = null): ShapedText = lock.withLock {
        if (closed) throw FacesClosedException()
        shapeAlone(text, font, options, cuts)
    }

    // Set, under the lock, as it closes: shaping after that is refused, as the fonts it would draw with are gone.
    private var closed = false

    private fun shapeAlone(text: String, font: Font, options: ShapingOptions, cuts: IntArray? = null): ShapedText {
        if (text.isEmpty()) return ShapedText(null, 0f, FloatArray(1))
        val fonts = fontRuns(text, font)
        val levels = bidiLevels(text)
        val handler = Collector(text, fonts, cuts)
        shaper.shape(text, fonts.map { FontRun(it.first, it.second) }.iterator(), bidiRuns(text, levels).iterator(), scriptRuns(text).iterator(), listOf(LanguageRun(text.length, language)).iterator(), options, Float.POSITIVE_INFINITY, handler)
        return handler.finish(levels)
    }

    /** Spans of [text] by the font drawing them: [font], or the system's choice for characters it has no glyph for. */
    private fun fontRuns(text: String, font: Font): List<Pair<Int, Font>> {
        val runs = ArrayList<Pair<Int, Font>>(1)
        var current = font
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val next = i + Character.charCount(cp)
            val type = Character.getType(cp)
            // Marks and joiners stay with what they mark; whitespace and controls draw in the face.
            val chosen = when {
                type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() ||
                    cp == 0x200D || cp in 0xFE00..0xFE0F -> current
                Character.isWhitespace(cp) || Character.isISOControl(cp) || font.getUTF32Glyph(cp) != 0.toShort() -> font
                else -> fallback(font, cp)
            }
            if (chosen !== current && i > 0) runs += i to current
            current = chosen
            i = next
        }
        runs += text.length to current
        return runs
    }

    private fun fallback(font: Font, cp: Int): Font {
        val typeface = manager.matchFamilyStyleCharacter(null, font.typeface?.fontStyle ?: org.jetbrains.skia.FontStyle.NORMAL, arrayOf(language), cp) ?: return font
        return fallbacks.getOrPut(font to typeface.uniqueId) {
            Font(typeface, font.size).also {
                it.edging = font.edging
                it.hinting = font.hinting
                it.isSubpixel = font.isSubpixel
                it.isEmboldened = font.isEmboldened
                it.skewX = font.skewX
            }
        }
    }

    /** Each character's embedding level, left to right at heart, as code reads; null where all of it runs left to right. */
    private fun bidiLevels(text: String): ByteArray? {
        if (!java.text.Bidi.requiresBidi(text.toCharArray(), 0, text.length)) return null
        val bidi = java.text.Bidi(text, java.text.Bidi.DIRECTION_LEFT_TO_RIGHT)
        return ByteArray(text.length) { bidi.getLevelAt(it).toByte() }
    }

    private fun bidiRuns(text: String, levels: ByteArray?): List<BidiRun> {
        if (levels == null) return listOf(BidiRun(text.length, 0))
        val runs = ArrayList<BidiRun>()
        for (i in 1..text.length) if (i == text.length || levels[i] != levels[i - 1]) runs += BidiRun(i, levels[i - 1].toInt())
        return runs
    }

    /** Spans of [text] by script, the characters every script shares (spaces, digits, punctuation) taken with their neighbours. */
    private fun scriptRuns(text: String): List<ScriptRun> {
        val runs = ArrayList<ScriptRun>(1)
        var current: Character.UnicodeScript? = null
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val script = Character.UnicodeScript.of(cp)
            if (script != Character.UnicodeScript.COMMON && script != Character.UnicodeScript.INHERITED && script != current) {
                if (current != null) runs += ScriptRun(i, tag(current))
                current = script
            }
            i += Character.charCount(cp)
        }
        runs += ScriptRun(text.length, tag(current ?: Character.UnicodeScript.LATIN))
        return runs
    }

    /** Collects what the shaper gives into one blob, keeping each run's glyph positions and characters. */
    private class Collector(private val text: String, private val fonts: List<Pair<Int, Font>>, private val cuts: IntArray?) : RunHandler {
        private val builder = TextBlobBuilder()
        // Where there are cuts, a builder a part, and whether each was given glyphs.
        private val partBuilders = cuts?.let { Array(it.size + 1) { TextBlobBuilder() } }
        private val partGlyphs = cuts?.let { BooleanArray(it.size + 1) }
        // Where the next run begins, summed in doubles ([placed]).
        private var x = 0.0
        private val runs = ArrayList<Placed>(1)
        private var work = 0

        class Placed(val start: Int, val end: Int, val level: Int, val left: Float, val right: Float, val xs: FloatArray, val clusters: IntArray)

        override fun beginLine() = Unit
        override fun runInfo(info: RunInfo?) = Unit
        override fun commitRunInfo() = Unit
        override fun runOffset(info: RunInfo?): Point = Point(x.toFloat(), 0f)

        override fun commitRun(info: RunInfo?, glyphs: ShortArray?, positions: Array<Point?>?, clusters: IntArray?) {
            if (info == null || glyphs == null || positions == null || clusters == null) return
            val start = info.rangeBegin
            val font = fonts.first { start < it.first }.second
            val (xs, advance) = placed(font, glyphs, positions, info.advanceX)
            if (partBuilders != null) {
                // Each glyph to the part its character lies in, runs of glyphs in one part appended together.
                var g = 0
                while (g < glyphs.size) {
                    val part = partOf(clusters[g])
                    var h = g + 1
                    while (h < glyphs.size && partOf(clusters[h]) == part) h++
                    partBuilders[part].appendRunPosH(font, glyphs.copyOfRange(g, h), xs.copyOfRange(g, h), 0f)
                    partGlyphs!![part] = true
                    g = h
                }
            } else if (glyphs.isNotEmpty()) {
                builder.appendRunPosH(font, glyphs, xs, 0f)
            }
            runs += Placed(start, info.rangeEnd, info.bidiLevel, x.toFloat(), (x + advance).toFloat(), xs, clusters)
            x += advance
        }

        /**
         * Where the shaper put a run's glyphs, without the drift of its float sums, and how far the run reaches. Skia adds
         * each glyph's advance to a float from where the run begins: past a few hundred glyphs that drifts by hundredths
         * of a pixel, so the same text shaped whole and shaped in pieces would put its characters apart. Each glyph is
         * placed here at its advances summed in doubles, with what the shaper moved it by beyond them (its offset, a
         * kern) kept: that is where the shaper's float sum stands from the same advances added as it adds them. One pass.
         */
        private fun placed(font: Font, glyphs: ShortArray, positions: Array<Point?>, runAdvance: Float): Pair<FloatArray, Double> {
            val widths = font.getWidths(glyphs)
            var summed = x.toFloat()
            var exact = x
            val xs = FloatArray(glyphs.size)
            work += glyphs.size
            for (g in glyphs.indices) {
                xs[g] = (exact + (positions[g]!!.x - summed)).toFloat()
                // The advance as the shaper is given it, rounded to 16.16 fixed point.
                val advance = kotlin.math.round(widths[g] * FIXED_ONE) / FIXED_ONE
                summed += advance
                exact += advance
            }
            return xs to (exact - x) + (x.toFloat() + runAdvance - summed)
        }

        override fun commitLine() = Unit

        /** The part (between [cuts]) character [offset] lies in. */
        private fun partOf(offset: Int): Int {
            val cuts = cuts!!
            var lo = 0
            var hi = cuts.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (cuts[mid] <= offset) lo = mid + 1 else hi = mid
            }
            return lo
        }

        fun finish(levels: ByteArray?): ShapedText {
            val edges = FloatArray(text.length + 1) { x.toFloat() }
            for (run in runs) {
                val rtl = run.level and 1 == 1
                // The glyphs of each cluster, from the character it begins at to the next cluster's.
                val starts = run.clusters.distinct().sorted().toIntArray()
                // Each glyph is placed in its cluster once: a line of many clusters takes time in step with its length.
                val lefts = FloatArray(starts.size) { Float.MAX_VALUE }
                val rights = FloatArray(starts.size) { -Float.MAX_VALUE }
                work += run.clusters.size
                for (g in run.clusters.indices) {
                    val k = starts.binarySearch(run.clusters[g])
                    lefts[k] = minOf(lefts[k], run.xs[g])
                    // Glyphs lie left to right whichever way the run reads: each reaches the next, the last the run's end.
                    rights[k] = maxOf(rights[k], if (g + 1 < run.xs.size) run.xs[g + 1] else run.right)
                }
                for ((k, cluster) in starts.withIndex()) {
                    val end = if (k + 1 < starts.size) starts[k + 1] else run.end
                    val left = lefts[k]
                    val right = rights[k]
                    if (left == Float.MAX_VALUE) continue
                    val count = (end - cluster).coerceAtLeast(1)
                    work += minOf(end, text.length) - cluster
                    for (j in cluster until minOf(end, text.length)) {
                        val share = (j - cluster).toFloat() / count * (right - left)
                        edges[j] = if (rtl) right - share else left + share
                    }
                }
            }
            // The end of text read right to left at its close is its left edge.
            if (levels != null && levels[text.length - 1].toInt() and 1 == 1) edges[text.length] = runs.last { it.end == text.length }.left
            if (partBuilders != null) {
                val parts = Array(partBuilders.size) { if (partGlyphs!![it]) partBuilders[it].build() else null }
                partBuilders.forEach { it.close() }
                builder.close()
                return ShapedText(null, x.toFloat(), edges, parts, work)
            }
            return ShapedText(if (runs.any { it.xs.isNotEmpty() }) builder.build() else null, x.toFloat(), edges, work = work).also { builder.close() }
        }
    }

    override fun close() = close {}

    /**
     * Lets go of the shaper and its fallback fonts, and with them [fonts], once no thread is shaping: a long line shaped
     * on its own thread may be mid-span as its view closes the faces, and finishes that span first.
     */
    fun close(fonts: () -> Unit) = lock.withLock {
        if (closed) return@withLock
        closed = true
        shaper.close()
        for (font in fallbacks.values) font.close()
        fallbacks.clear()
        fonts()
    }

    private companion object {
        /** ISO 15924 tags of the scripts HarfBuzz shapes by their own rules; others shape as the common script. */
        val TAGS = mapOf(
            "LATIN" to "Latn", "GREEK" to "Grek", "CYRILLIC" to "Cyrl", "ARMENIAN" to "Armn", "HEBREW" to "Hebr", "ARABIC" to "Arab",
            "SYRIAC" to "Syrc", "THAANA" to "Thaa", "DEVANAGARI" to "Deva", "BENGALI" to "Beng", "GURMUKHI" to "Guru", "GUJARATI" to "Gujr",
            "ORIYA" to "Orya", "TAMIL" to "Taml", "TELUGU" to "Telu", "KANNADA" to "Knda", "MALAYALAM" to "Mlym", "SINHALA" to "Sinh",
            "THAI" to "Thai", "LAO" to "Laoo", "TIBETAN" to "Tibt", "MYANMAR" to "Mymr", "GEORGIAN" to "Geor", "HANGUL" to "Hang",
            "ETHIOPIC" to "Ethi", "KHMER" to "Khmr", "MONGOLIAN" to "Mong", "HIRAGANA" to "Hira", "KATAKANA" to "Kana", "HAN" to "Hani",
            "BOPOMOFO" to "Bopo", "NKO" to "Nkoo", "TIFINAGH" to "Tfng", "JAVANESE" to "Java", "BALINESE" to "Bali",
        )

        fun tag(script: Character.UnicodeScript): String = TAGS[script.name] ?: "Zyyy"
    }
}

/** One in 16.16 fixed point, as HarfBuzz is given a glyph's advance. */
private const val FIXED_ONE = 65536f
