package ditto.ide.code

/**
 * A place in text: its [line] and the [column] within it, both from 0, the column counted in UTF-16 units as Kotlin's
 * strings are. Places compare in reading order. Packed in one Long, so carets and spans cost nothing to make.
 */
@JvmInline
value class Place(private val packed: Long) : Comparable<Place> {
    constructor(line: Int, column: Int) : this((line.toLong() shl 32) or (column.toLong() and 0xFFFF_FFFFL))

    val line: Int get() = (packed ushr 32).toInt()
    val column: Int get() = packed.toInt()

    override fun compareTo(other: Place): Int = packed.compareTo(other.packed)

    override fun toString(): String = "${line + 1}:${column + 1}"

    companion object {
        val START = Place(0, 0)
    }
}

/**
 * One change to a [TextBuffer]: [removed] taken from [start] and [inserted] put there. It knows where the text it
 * touched ended before ([oldEnd]) and ends now ([newEnd]), so carets, highlighting and diagnostics move with it.
 */
class TextChange(val start: Place, val removed: String, val inserted: String) {
    val oldEnd: Place = endOf(start, removed)
    val newEnd: Place = endOf(start, inserted)

    /** How many lines it added, or took away when below nought. */
    val lineDelta: Int get() = newEnd.line - oldEnd.line

    /** The change that undoes this one. */
    fun inverse(): TextChange = TextChange(start, inserted, removed)

    /**
     * Where [place], in the text as it was, lies after this change: before it, it stays; after it, it moves by what was
     * put in and taken out; inside what was taken out, it goes to its start, or to the end of what was put in when
     * [after] (a caret typing at the place is left behind what it typed).
     */
    fun map(place: Place, after: Boolean = false): Place = when {
        place < start -> place
        place == start && removed.isEmpty() -> if (after) newEnd else place
        place < oldEnd -> if (after) newEnd else start
        place.line == oldEnd.line -> Place(newEnd.line, newEnd.column + place.column - oldEnd.column)
        else -> Place(place.line + lineDelta, place.column)
    }

    override fun toString(): String = "at $start take \"$removed\" put \"$inserted\""

    companion object {
        /** Where [text] put at [start] ends. */
        fun endOf(start: Place, text: String): Place {
            val last = text.lastIndexOf('\n')
            if (last < 0) return Place(start.line, start.column + text.length)
            var lines = 0
            for (c in text) if (c == '\n') lines++
            return Place(start.line + lines, text.length - last - 1)
        }
    }
}

/**
 * The text a code editor holds, line by line: each line is its own string, so a key typed in a huge file remakes one
 * short line, and highlighting, drawing and diagnostics work line by line. Line breaks are `\n` within; the file's own
 * ([lineSeparator], `\r\n` for a file written so) comes back as it is [saved]. Changes go through [replace], which tells
 * each [listen]er; [revision] counts them.
 *
 * Read and changed on the interface's thread; a [snapshot] of its lines is what other threads read.
 */
class TextBuffer(text: String = "") {
    private var lines: Array<String?> = arrayOfNulls(16)

    var lineCount: Int = 0
        private set

    /** The line break its file used: `\r\n` where most of its lines ended so, else `\n`. */
    var lineSeparator: String = "\n"

    /** Counts the changes made, so what was worked out from the text knows when it is out of date. */
    var revision: Long = 0
        private set

    /** Where each line starts in [text], as far as [startsKnown] lines are worked out; the rest work out as asked. */
    private var starts = IntArray(16)
    private var startsKnown = 0

    private val listeners = ArrayList<(TextChange) -> Unit>()

    init {
        setText(text)
    }

    /** Line [index], without its line break. */
    fun line(index: Int): String = lines[index]!!

    /** How long line [index] is. */
    fun lineLength(index: Int): Int = lines[index]!!.length

    /** The last place in the text. */
    val end: Place get() = Place(lineCount - 1, lineLength(lineCount - 1))

    /** How long the whole text is, line breaks counted as one each; kept as it changes, so asking costs nothing. */
    var length: Int = 0
        private set

    /** The whole text, lines joined by `\n`. */
    val text: String
        get() {
            val out = StringBuilder(length)
            for (i in 0 until lineCount) {
                if (i > 0) out.append('\n')
                out.append(lines[i])
            }
            return out.toString()
        }

    /** The text as its file holds it: its lines joined by its own [lineSeparator]. */
    val saved: String get() = if (lineSeparator == "\n") text else text.replace("\n", lineSeparator)

    /** The text between [from] and [to]. */
    fun text(from: Place, to: Place): String {
        val a = clamp(minOf(from, to))
        val b = clamp(maxOf(from, to))
        if (a.line == b.line) return line(a.line).substring(a.column, b.column)
        val out = StringBuilder()
        out.append(line(a.line), a.column, lineLength(a.line))
        for (i in a.line + 1 until b.line) out.append('\n').append(lines[i])
        out.append('\n').append(line(b.line), 0, b.column)
        return out.toString()
    }

    /**
     * Whether lines [from] to [to] (both included), joined by `\n`, are what [other] holds from [at]: compared in place,
     * with nothing made, so a huge text compares at the speed of memory.
     */
    fun regionMatches(from: Int, to: Int, other: String, at: Int): Boolean {
        var o = at
        for (i in from..to) {
            val line = lines[i]!!
            if (i > from) {
                if (o >= other.length || other[o] != '\n') return false
                o++
            }
            if (!other.regionMatches(o, line, 0, line.length)) return false
            o += line.length
        }
        return true
    }

    /** Whether the whole text is [other], compared in place ([regionMatches]). */
    fun contentEquals(other: String): Boolean = other.length == length && regionMatches(0, lineCount - 1, other, 0)

    /** The lines as they stand, for another thread to read while this one goes on changing. */
    fun snapshot(): List<String> = Array(lineCount) { lines[it]!! }.asList()

    /** [place] brought inside the text: its line within the lines, its column within its line. */
    fun clamp(place: Place): Place {
        val line = place.line.coerceIn(0, lineCount - 1)
        return Place(line, place.column.coerceIn(0, lineLength(line)))
    }

    /** Where [place] is in [text], counted in UTF-16 units. */
    fun offsetOf(place: Place): Int {
        val at = clamp(place)
        knowStarts(at.line)
        return starts[at.line] + at.column
    }

    /** The place [offset] in [text] is at. */
    fun placeOf(offset: Int): Place {
        // The lines' starts worked out only as far as [offset]: after an edit, a place near it costs no pass to the end.
        if (startsKnown == 0) knowStarts(0)
        var known = startsKnown - 1
        var step = 64
        while (known < lineCount - 1 && starts[known] <= offset) {
            known = minOf(lineCount - 1, known + step)
            step *= 2
            knowStarts(known)
        }
        val at = offset.coerceIn(0, starts[known] + if (known == lineCount - 1) lineLength(known) else 0)
        var low = 0
        var high = known
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (starts[middle] <= at) low = middle else high = middle - 1
        }
        return Place(low, (at - starts[low]).coerceAtMost(lineLength(low)))
    }

    private fun knowStarts(upTo: Int) {
        if (upTo < startsKnown) return
        if (starts.size < lineCount) starts = starts.copyOf(maxOf(lineCount, starts.size * 2))
        if (startsKnown == 0) {
            starts[0] = 0
            startsKnown = 1
        }
        for (i in startsKnown..upTo) starts[i] = starts[i - 1] + lines[i - 1]!!.length + 1
        startsKnown = upTo + 1
    }

    /** Has [listener] told of every change from now on, after it is made; closing it stops that. */
    fun listen(listener: (TextChange) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    /** Takes what lies between [from] and [to] out and puts [inserted] there, telling the listeners. */
    fun replace(from: Place, to: Place, inserted: String): TextChange {
        val a = clamp(minOf(from, to))
        val b = clamp(maxOf(from, to))
        val clean = if ('\r' in inserted) normalise(inserted) else inserted
        val change = TextChange(a, text(a, b), clean)
        apply(change)
        return change
    }

    /** Makes [change], one made of this text as it stands, as [replace] does. */
    fun apply(change: TextChange) {
        val a = change.start
        val b = change.oldEnd
        val head = line(a.line).substring(0, a.column)
        val tail = line(b.line).substring(b.column)
        val inserted = change.inserted
        val removedLines = b.line - a.line + 1
        val newLines: Array<String> = if ('\n' !in inserted) {
            arrayOf(head + inserted + tail)
        } else {
            val parts = inserted.split('\n')
            Array(parts.size) { i ->
                when (i) {
                    0 -> head + parts[0]
                    parts.lastIndex -> parts[i] + tail
                    else -> parts[i]
                }
            }
        }
        splice(a.line, removedLines, newLines)
        length += inserted.length - change.removed.length
        startsKnown = minOf(startsKnown, a.line + 1)
        revision++
        for (listener in listeners.toTypedArray()) listener(change)
    }

    /** Puts [text] in place of the whole text, as a file read anew does, telling the listeners. */
    fun reset(text: String): TextChange = replace(Place.START, end, text)

    private fun setText(text: String) {
        lineSeparator = separatorOf(text)
        val parts = normalise(text).split('\n')
        lines = arrayOfNulls(maxOf(16, parts.size + parts.size / 4))
        for ((i, part) in parts.withIndex()) lines[i] = part
        lineCount = parts.size
        length = parts.sumOf { it.length } + parts.size - 1
        startsKnown = 0
    }

    private fun splice(at: Int, remove: Int, insert: Array<String>) {
        val delta = insert.size - remove
        if (delta != 0) {
            val count = lineCount + delta
            if (count > lines.size) lines = lines.copyOf(maxOf(count, lines.size + lines.size / 2))
            System.arraycopy(lines, at + remove, lines, at + insert.size, lineCount - at - remove)
            if (delta < 0) java.util.Arrays.fill(lines, count, lineCount, null)
            lineCount = count
        }
        System.arraycopy(insert, 0, lines, at, insert.size)
    }

    companion object {
        private fun normalise(text: String): String = if ('\r' !in text) text else text.replace("\r\n", "\n").replace('\r', '\n')

        /** The line break [text] is written with: `\r\n` where most of its lines end so, else `\n`. */
        fun separatorOf(text: String): String {
            if ('\r' !in text) return "\n"
            val breaks = text.count { it == '\n' }
            return if (breaks > 0 && countCrlf(text) * 2 > breaks) "\r\n" else "\n"
        }

        private fun countCrlf(text: String): Int {
            var count = 0
            var at = text.indexOf("\r\n")
            while (at >= 0) {
                count++
                at = text.indexOf("\r\n", at + 2)
            }
            return count
        }
    }
}
