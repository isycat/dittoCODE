package ditto.ide.markdown

/**
 * Maps offsets in rendered text to offsets in the Markdown source and back. The rendered text is a sequence of pieces:
 * either source characters copied one-to-one, or display characters standing for a source range as a unit (a soft
 * break for a newline plus quote marks, an image placeholder for its markup, code padding for nothing). Source between
 * pieces is hidden markup. Source offsets are those of the text the nodes were parsed from.
 */
internal class SourceMap {
    private var count = 0
    private var displays = IntArray(8)
    private var displayLengths = IntArray(8)
    private var sources = IntArray(8)
    private var sourceLengths = IntArray(8)

    /** Rendered text length. */
    var length = 0
        private set

    val isEmpty: Boolean get() = count == 0

    /** Source start of the first piece and end of the last. */
    val sourceStart: Int get() = if (count == 0) 0 else sources[0]
    val sourceEnd: Int get() = if (count == 0) 0 else sources[count - 1] + sourceLengths[count - 1]

    /** Adds a piece: [displayLength] display characters at [display] for the source range [source], [sourceLength] long. */
    fun add(display: Int, displayLength: Int, source: Int, sourceLength: Int) {
        if (displayLength <= 0) return
        if (count == displays.size) {
            displays = displays.copyOf(count * 2)
            displayLengths = displayLengths.copyOf(count * 2)
            sources = sources.copyOf(count * 2)
            sourceLengths = sourceLengths.copyOf(count * 2)
        }
        // Merge with the previous piece when both are one-to-one and contiguous.
        val last = count - 1
        if (last >= 0 && displayLength == sourceLength && displayLengths[last] == sourceLengths[last] &&
            displays[last] + displayLengths[last] == display && sources[last] + sourceLengths[last] == source
        ) {
            displayLengths[last] += displayLength
            sourceLengths[last] += sourceLength
        } else {
            displays[count] = display
            displayLengths[count] = displayLength
            sources[count] = source
            sourceLengths[count] = sourceLength
            count++
        }
        length = maxOf(length, display + displayLength)
    }

    /** Places a text that renders nothing (an empty table cell) at [source], where its caret stands and its first character goes. */
    fun stand(source: Int) {
        check(count == 0) { "a text with pieces has its place" }
        sources[0] = source
        count = 1
    }

    /**
     * Adds [literal], rendered at [display], aligned with its source [from]..[to]. Matching characters map one-to-one;
     * escape backslashes and source the literal omits (trailing spaces, a task box) are hidden; an entity maps as a unit
     * to its decoded character. With [entities] false (code spans) there are no escapes or entities.
     */
    fun addText(display: Int, literal: String, source: CharSequence, from: Int, to: Int, entities: Boolean = true) {
        var i = 0
        var j = from
        var runStart = 0
        var runSource = from
        fun flush() {
            if (i > runStart) add(display + runStart, i - runStart, runSource, i - runStart)
        }
        // After skipping source, require the next 3 characters to match too, so the `x` in a task box `[x]` is not
        // matched to text starting with x.
        var searching = false
        fun agrees(): Boolean {
            if (!searching) return true
            val ahead = minOf(3, literal.length - i, to - j)
            return (0 until ahead).all { literal[i + it] == source[j + it] }
        }
        var escaped = false
        while (i < literal.length && j < to) {
            val c = literal[i]
            val s = source[j]
            // Unknown entities are kept literally by the parser.
            val entity = (if (s == '&' && entities && !escaped) entityEnd(source, j, to) else -1)
                .takeUnless { it > 0 && literal.startsWith(source.subSequence(j, it).toString(), i) } ?: -1
            escaped = false
            when {
                entity > 0 -> {
                    flush()
                    val read = if (c.isHighSurrogate() && i + 1 < literal.length) 2 else 1
                    add(display + i, read, j, entity - j)
                    i += read
                    j = entity
                    searching = false
                }
                s == '\\' && entities && j + 1 < to && source[j + 1] == c && c in ESCAPABLE -> {
                    flush()
                    j++
                    escaped = true
                }
                s == c && agrees() -> {
                    if (i == runStart) runSource = j
                    i++
                    j++
                    searching = false
                    continue
                }
                else -> {
                    flush()
                    j++
                    searching = true
                }
            }
            runStart = i
            runSource = j
        }
        flush()
        // Literal characters left after the source ends map to its end.
        if (i < literal.length) add(display + i, literal.length - i, to, 0)
    }

    private companion object {
        /** ASCII punctuation, which CommonMark lets a backslash escape. */
        const val ESCAPABLE = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"
    }

    /** End (after `;`) of the entity at [at] (`&amp;`, `&#38;`, `&#x26;`), or -1. */
    private fun entityEnd(source: CharSequence, at: Int, to: Int): Int {
        var k = at + 1
        while (k < to && k - at <= 33 && (source[k].isLetterOrDigit() || source[k] == '#')) k++
        return if (k < to && k > at + 1 && source[k] == ';') k + 1 else -1
    }

    /** The last piece beginning at or before display offset [display], or -1. */
    private fun pieceAtDisplay(display: Int): Int {
        var low = 0
        var high = count - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (displays[mid] <= display) {
                found = mid
                low = mid + 1
            } else high = mid - 1
        }
        return found
    }

    /**
     * Source offset for display offset [display]. Inside a piece: the matching character. At a boundary: the end of the
     * previous piece, or with [after] the start of the next (past hidden markup).
     */
    fun toSource(display: Int, after: Boolean = false): Int {
        if (count == 0) return 0
        val p = pieceAtDisplay(display)
        if (p < 0) return sources[0]
        val into = display - displays[p]
        val pieceEnd = sources[p] + sourceLengths[p]
        return when {
            into == 0 -> if (!after && p > 0 && displays[p - 1] + displayLengths[p - 1] == display) sources[p - 1] + sourceLengths[p - 1] else sources[p]
            into >= displayLengths[p] -> if (after && p + 1 < count) sources[p + 1] else pieceEnd
            displayLengths[p] == sourceLengths[p] -> sources[p] + into
            // Inside a unit piece: its source start, or its end past the middle.
            into * 2 < displayLengths[p] -> sources[p]
            else -> pieceEnd
        }
    }

    /**
     * Display offset for source offset [source]. Inside a one-to-one piece: the matching character. Inside a unit
     * piece: its start, or its end past the middle. In hidden markup: the boundary between the pieces.
     */
    fun toDisplay(source: Int): Int {
        if (count == 0) return 0
        // Last piece starting at or before [source].
        var low = 0
        var high = count - 1
        var p = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (sources[mid] <= source) {
                p = mid
                low = mid + 1
            } else high = mid - 1
        }
        if (p < 0) return displays[0]
        val into = source - sources[p]
        return when {
            into >= sourceLengths[p] -> displays[p] + displayLengths[p]
            displayLengths[p] == sourceLengths[p] -> displays[p] + into
            into * 2 < sourceLengths[p] -> displays[p]
            else -> displays[p] + displayLengths[p]
        }
    }
}
