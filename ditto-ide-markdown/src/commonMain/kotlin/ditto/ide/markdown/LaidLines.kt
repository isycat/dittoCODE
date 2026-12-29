package ditto.ide.markdown

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

/** Lays out a part of a text ([wrap] pixels wide, or as wide as it is where null), the placeholders in it given by their place in the part. */
internal typealias LayOut = (part: AnnotatedString, placeholders: List<AnnotatedString.Range<Placeholder>>, wrap: Int?) -> TextLayoutResult

/**
 * The lines of one text of [TextLines], kept from one of its layouts to the next, so that a key in a long paragraph lays
 * out the lines it changes and not every other one again. A line is where its text breaks from where it starts, which
 * what comes after the next line's end has no say in, nor what stands before it where a space does and no word longer
 * than a line follows: so a text is laid out a few lines at a time ([PART]), and a line is taken over from the last layout where the
 * text and the styles it was broken by are as they were, wherever it now starts. At a word longer than a line, where a
 * line breaks depends on where the layout started, so such a line is laid out from the last start that does not.
 */
internal class LaidLines {
    /** What every line's layout depends on beside the text: another gives other lines. */
    data class Setting(
        val style: TextStyle, val families: Map<FontFamily, String>, val density: Float, val fontScale: Float,
        val width: Int, val indent: Int, val wraps: Boolean, val softWrap: Boolean,
    )

    /** A line's own layout ([layout], where the text draws its lines itself) and the row its glyphs stand on ([first]). */
    class Drawn(val end: Int, val layout: TextLayoutResult?, val first: Int)

    /**
     * Where a line of the text ends ([end], its line break included), where the next starts ([next], -1 after the last),
     * and what of the text was read to know that: from [from], the line's own start where it is [free] of what stands
     * before it, to [seen].
     */
    private class Break(val end: Int, val next: Int, val from: Int, val seen: Int, val free: Boolean)

    /** One layout: its text and what was found of it, by where each line starts. */
    private class Pass(val setting: Setting, val text: AnnotatedString, val placeholders: List<AnnotatedString.Range<Placeholder>>) {
        val breaks = HashMap<Int, Break>()
        val drawn = HashMap<Int, Drawn>()
        var wholeSingleLine: TextLayoutResult? = null
        private val objects = if (placeholders.isEmpty()) emptySet() else placeholders.mapTo(HashSet()) { it.start }

        /** Whether a space or a line break stands at [at]; an inline object is none, whatever text stands for it. */
        fun space(at: Int) = text[at].isWhitespace() && at !in objects

        /**
         * Whether a line from [start] to [end] breaks there whatever stands before it: spaces stand before both, and the
         * word after it, which ends before [seen], where the next line does, fits a line.
         */
        fun free(start: Int, end: Int, seen: Int) = start > 0 && space(start - 1) &&
            (end == text.length || space(end - 1) && (seen == text.length || (end until seen).any(::space)))
    }

    /** What changed from one text to the next: [from] to [oldTo] of the one is [from] to [newTo] of the other, the rest the same. */
    internal class Change(val from: Int, val oldTo: Int, val newTo: Int) {
        /** Where [at], outside the change, was; -1 in it. */
        fun was(at: Int): Int = if (at >= newTo) at - newTo + oldTo else if (at <= from) at else -1
    }

    // The last layouts, newest first: a table lays its cells out in more than one width.
    private val passes = ArrayList<Pass>()
    private var last: Pass? = null
    private var now: Pass? = null
    private var change: Change? = null

    /** How many parts were laid out, for tests. */
    var parts = 0
        private set

    /** Starts the layout of [text] in [setting]. */
    fun begin(setting: Setting, text: AnnotatedString, placeholders: List<AnnotatedString.Range<Placeholder>>) {
        val before = passes.firstOrNull { it.setting == setting }
        last = before
        change = before?.let { changed(it.text, it.placeholders, text, placeholders) }
        if (before != null) passes.remove(before)
        now = Pass(setting, text, placeholders).also { passes.add(0, it) }
        if (passes.size > PASSES) passes.removeAt(passes.lastIndex)
    }

    /**
     * The lines of the text begun, each from its start to its end without the line break it ends with: as Compose breaks
     * them, but for a break [kept] says a browser would not make, which goes back to the last place [breaks] says a line
     * may end, else on to the first after.
     */
    fun lines(kept: ((Int) -> Boolean)?, breaks: (Int) -> Boolean, layOut: LayOut): List<Pair<Int, Int>> {
        val pass = now!!
        val text = pass.text
        // Unwrapped text (code blocks, source blocks) breaks only at explicit newlines: no full-block Skia shaping pass needed.
        if (!pass.setting.wraps && text.text.none { it == '\r' || it == '\u2028' || it == '\u2029' }) {
            val raw = text.text
            val lines = ArrayList<Pair<Int, Int>>()
            var start = 0
            while (true) {
                val nl = raw.indexOf('\n', start)
                if (nl < 0) {
                    lines += start to raw.length
                    return lines
                }
                lines += start to nl
                start = nl + 1
            }
        }
        val lines = ArrayList<Pair<Int, Int>>()
        var start = 0
        // Where the layout the line at [start] is part of starts, or could.
        var from = 0
        var size = PART
        fun known(at: Int) = (pass.breaks[at] ?: taken(at)?.also { pass.breaks[at] = it })?.takeIf { it.free || it.from == from }
        while (true) {
            var line = known(start)
            if (line == null) {
                if (start == from || pass.space(start - 1)) {
                    breakFrom(pass, start, start, size, layOut)
                    line = known(start)
                }
                if (line == null) {
                    breakFrom(pass, from, start, size, layOut)
                    line = pass.breaks[start]
                }
                if (line == null) {
                    breakFrom(pass, start, start, size, layOut)
                    line = pass.breaks.getValue(start)
                }
                if (pass.setting.indent == 0) size = (size * 2).coerceAtMost(LONGEST_PART)
            }
            if (line.free) from = start
            val held = line.end > start && text[line.end - 1] == '\n'
            if (line.next < 0 || held || !pass.setting.wraps || kept?.invoke(line.next) != true) {
                lines += start to if (held) line.end - 1 else line.end
                if (line.next < 0) break
                start = line.next
                // Under a first line with a width of its own every line is laid out from its own start.
                if (pass.setting.indent != 0 && pass.setting.wraps) from = start
                continue
            }
            val back = (line.next - 1 downTo start + 1).firstOrNull(breaks)
            val at = back ?: (line.next + 1..text.length).first { breaks(it) || text[it - 1] == '\n' }
            val newline = at > 0 && at < text.length && text[at - 1] == '\n'
            lines += start to if (newline) at - 1 else at
            if (at >= text.length) break
            start = at
            from = at
            // What was laid out past here starts its lines elsewhere.
            size = PART
        }
        return lines
    }

    /** The line from [start] to [end] as it was laid out last, where nothing of it changed. */
    fun drawn(start: Int, end: Int): Drawn? {
        val change = change ?: return null
        val was = if (end <= change.from) start else if (start >= change.newTo) change.was(start) else return null
        return last!!.drawn[was]?.takeIf { it.end - was == end - start }
    }

    /** Keeps [layout] and [first] of the line from [start] to [end] for the next layout. */
    fun keep(start: Int, end: Int, layout: TextLayoutResult?, first: Int) {
        now!!.drawn[start] = Drawn(end, layout, first)
    }

    /** The whole text's layout when [lines] broke it into a single unwrapped line that fits its width. */
    fun singleLine(): TextLayoutResult? = now?.wholeSingleLine

    /** The break of the line from [start] as the last layout had it, where nothing it was found by changed. */
    private fun taken(start: Int): Break? {
        val change = change ?: return null
        val old = last!!
        val was = change.was(start)
        // The first line may have a width of its own.
        if (was < 0 || old.setting.indent != 0 && (was == 0) != (start == 0)) return null
        val line = old.breaks[was] ?: return null
        val same = change.from == change.oldTo && change.from == change.newTo
        // What is typed right after the last word read makes it longer.
        val before = was == start && line.next >= 0 && (line.seen < change.from || line.seen == change.from && old.space(line.seen - 1))
        val after = line.from >= change.oldTo && start >= change.newTo
        if (!same && !before && !after) return null
        val by = start - was
        return Break(line.end + by, if (line.next < 0) -1 else line.next + by, line.from + by, line.seen + by, line.free && start > 0 && now!!.space(start - 1))
    }

    /**
     * Lays out the text from [from] on, to about [size] characters past [start], or as many more as it takes to find
     * where the line at [start] ends, and keeps each line found.
     */
    private fun breakFrom(pass: Pass, from: Int, start: Int, size: Int, layOut: LayOut) {
        val text = pass.text
        val setting = pass.setting
        var length = size
        while (true) {
            var to = if (text.length - start <= length + length / 2) text.length else start + length
            if (!setting.wraps && to < text.length) to = text.indexOf('\n', to).let { if (it < 0) text.length else it + 1 }
            for (range in pass.placeholders) if (range.start < to && range.end > to) to = range.end
            val whole = from == 0 && to == text.length
            val part = if (whole) text else text.subSequence(from, to)
            val within = if (whole) pass.placeholders
            else pass.placeholders.filter { it.start >= from && it.end <= to }.map { it.copy(start = it.start - from, end = it.end - from) }
            val wrapWidth = if (setting.wraps) (setting.width - (if (from == 0) setting.indent else 0)).coerceAtLeast(1) else null
            val laid = layOut(part, within, wrapWidth)
            parts++
            val count = laid.lineCount
            if (whole && count == 1 && !laid.didOverflowWidth && (wrapWidth == null || laid.size.width < wrapWidth) && (text.isEmpty() || text[text.lastIndex] != '\n')) {
                pass.wholeSingleLine = laid
            }
            // Of a part of the text, the last line would go on, and so may a word that makes the lines before it end where they do.
            var sure = if (to == text.length) count else count - 3
            // Under a first line with a width of its own every line is laid out from its own start.
            if (setting.indent != 0 && setting.wraps) sure = sure.coerceAtMost(1)
            // The empty line after a line break that ends the text is said to start before the break: it starts after.
            fun startOf(line: Int) = from + (if (line == 0) 0 else maxOf(laid.getLineStart(line), laid.getLineEnd(line - 1, visibleEnd = false)))
            var depends = from
            for (line in 0 until sure) {
                val at = startOf(line)
                // A last line of one inline object is said to end before it.
                val end = if (to == text.length && line == count - 1) to else from + laid.getLineEnd(line, visibleEnd = false)
                val next = if (line + 1 < count) startOf(line + 1) else -1
                // The word after the line is read to its end, or to where it is longer than a line.
                fun endOf(line: Int) = if (line < count) from + laid.getLineEnd(line, visibleEnd = false) else text.length
                val seen = endOf(line + 1).let { if (it == text.length || (end until it).any(pass::space)) it else endOf(line + 2) }
                val free = pass.free(at, end, seen)
                if (free) depends = at
                if (pass.breaks[at]?.free != true) pass.breaks[at] = Break(end, next, depends, seen, free)
            }
            if (sure > 0 && startOf(sure - 1) >= start || to == text.length) return
            length *= 2
        }
    }

    internal companion object {
        /** How many characters are laid out at first: about five lines of a page. */
        private const val PART = 600
        private const val LONGEST_PART = 9600
        private const val PASSES = 3

        /**
         * What changed between two texts and their placeholders: what differs in the text, and where a style or a
         * placeholder stands that the other has not in the same place. Null where they cannot be compared.
         */
        fun changed(
            old: AnnotatedString, oldPlaceholders: List<AnnotatedString.Range<Placeholder>>,
            new: AnnotatedString, newPlaceholders: List<AnnotatedString.Range<Placeholder>>,
        ): Change? {
            if (old.paragraphStyles != new.paragraphStyles) return null
            val a = old.text
            val b = new.text
            val shorter = minOf(a.length, b.length)
            var from = 0
            while (from < shorter && a[from] == b[from]) from++
            var tail = 0
            while (tail < shorter - from && a[a.length - 1 - tail] == b[b.length - 1 - tail]) tail++
            val oldTo = a.length - tail
            val newTo = b.length - tail
            var low = from
            var high = oldTo
            // Whether place [x] of the old text is place [y] of the new.
            fun same(x: Int, y: Int) = x <= from && x == y || x >= oldTo && x - oldTo == y - newTo
            fun <T> compare(was: List<AnnotatedString.Range<out T>>, isNow: List<AnnotatedString.Range<out T>>) {
                fun equal(x: AnnotatedString.Range<out T>, y: AnnotatedString.Range<out T>) = same(x.start, y.start) && same(x.end, y.end) && x.item == y.item
                val fewer = minOf(was.size, isNow.size)
                var front = 0
                while (front < fewer && equal(was[front], isNow[front])) front++
                var back = 0
                while (back < fewer - front && equal(was[was.size - 1 - back], isNow[isNow.size - 1 - back])) back++
                for (i in front until was.size - back) {
                    low = minOf(low, was[i].start)
                    high = maxOf(high, was[i].end)
                }
                for (i in front until isNow.size - back) {
                    low = minOf(low, isNow[i].start)
                    high = maxOf(high, isNow[i].end - newTo + oldTo)
                }
            }
            compare(old.spanStyles, new.spanStyles)
            compare(oldPlaceholders, newPlaceholders)
            return Change(low, high, high - oldTo + newTo)
        }
    }
}
