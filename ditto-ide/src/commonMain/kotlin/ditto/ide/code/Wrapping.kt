@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package ditto.ide.code

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.math.max

/**
 * Caret movement by a view's rendered rows: up and down at an x position, Home, End, Left and Right. The code view uses
 * [Rows] (lines or wrapped rows); other views, such as the live Markdown view, implement their own.
 */
interface RowMoves {
    /** X position of [place] in its row, in the view's units; kept as the goal when moving up and down. */
    fun xOf(buffer: TextBuffer, place: Place): Int

    /** The place [rows] rows below (negative: above) [place], nearest [x]; the text start or end past the ends. */
    fun step(buffer: TextBuffer, place: Place, rows: Int, x: Int): Place

    /** Home target from [place]. */
    fun home(buffer: TextBuffer, place: Place): Place

    /** End target from [place]. */
    fun end(buffer: TextBuffer, place: Place): Place

    /** Left/Right target from [place] by character or word; null to use the plain text step. */
    fun horizontal(buffer: TextBuffer, place: Place, right: Boolean, word: Boolean): Place? = null

    /**
     * What [asked], which typing, a paste, a cut or a delete (it [deletes]) would change at [selection], changes in this
     * view; null for nothing. A view that draws text in cells keeps what stands between them.
     */
    fun fitted(buffer: TextBuffer, selection: Selection, asked: CodeEditor.Replacement, deletes: Boolean): CodeEditor.Replacement? = asked
}

/**
 * How a text's lines stand in rows on the screen: one row a line, or with word wrap on, as many as each needs to fit
 * the view's width. The view draws by these rows and carets move by them; x is counted in cells, from the wrap indent
 * on continuation rows.
 */
interface Rows : RowMoves {
    /** How many rows all the lines take. */
    val total: Int

    /** The row [line] begins on. */
    fun rowOf(line: Int): Int

    /** The line on row [row]. */
    fun lineAt(row: Int): Int

    /** The columns where [line]'s rows after its first begin; empty where it takes one row. */
    fun breaks(line: Int): IntArray

    /** How many cells in a row after a line's first stands, as wrapped rows keep their line's indent. */
    fun indent(line: Int): Int

    /** Counts what changes the rows without the text changing (hints), so what is built from them builds again. */
    val version: Long get() = 0L

    /** How many rows stand above [line]'s text that hold none of it ([BlockRows]): its [rowOf] is its text's. */
    fun above(line: Int): Int = 0

    /** Whether [line] takes no row, folded away inside a collapsed region. */
    fun hidden(line: Int): Boolean = false

    /** Which of its line's rows [place] stands on: the last whose start is at or before it. */
    fun segmentOf(place: Place): Int = segmentOf(breaks(place.line), place.column)

    /** The first column of [line]'s row [segment]. */
    fun segmentStart(line: Int, segment: Int): Int = segmentStart(breaks(line), segment)

    /** The column [line]'s row [segment] ends at: where the next begins, or the line's end. */
    fun segmentEnd(line: Int, segment: Int, length: Int): Int = segmentEnd(breaks(line), segment, length)

    override fun xOf(buffer: TextBuffer, place: Place): Int {
        val breaks = breaks(place.line)
        val segment = segmentOf(breaks, place.column)
        val text = buffer.line(place.line)
        val lead = if (segment > 0) indent(place.line) else 0
        return lead + CodeActions.visualColumn(text, place.column) - CodeActions.visualColumn(text, segmentStart(breaks, segment))
    }

    override fun step(buffer: TextBuffer, place: Place, rows: Int, x: Int): Place {
        val target = rowOf(place.line) + segmentOf(place) + rows
        return when {
            target < 0 -> Place.START
            target >= total -> buffer.end
            else -> {
                val line = lineAt(target)
                val text = buffer.line(line)
                val breaks = breaks(line)
                val segment = (target - rowOf(line)).coerceIn(0, breaks.size)
                val start = segmentStart(breaks, segment)
                val lead = if (segment > 0) indent(line) else 0
                val column = CodeActions.columnAt(text, CodeActions.visualColumn(text, start) + max(0, x - lead))
                Place(line, column.coerceIn(start, lastInRow(breaks, segment, text.length)))
            }
        }
    }

    /** Last caret column in [line]'s row [segment]: the line end on the last row, else before the trailing space. */
    fun lastInRow(buffer: TextBuffer, line: Int, segment: Int): Int = lastInRow(breaks(line), segment, buffer.lineLength(line))

    /** Home: first non-space character, then column 0; on a continuation row, the row start, where it stays. */
    override fun home(buffer: TextBuffer, place: Place): Place {
        val breaks = breaks(place.line)
        val segment = segmentOf(breaks, place.column)
        if (segment > 0) return Place(place.line, segmentStart(breaks, segment))
        val code = buffer.line(place.line).takeWhile { it == ' ' || it == '\t' }.length
        return Place(place.line, if (place.column == code) 0 else code)
    }

    /** End: the row's end, where it stays; never on to the next row. */
    override fun end(buffer: TextBuffer, place: Place): Place {
        val breaks = breaks(place.line)
        return Place(place.line, lastInRow(breaks, segmentOf(breaks, place.column), buffer.lineLength(place.line)))
    }

    companion object {
        fun segmentOf(breaks: IntArray, column: Int): Int {
            var segment = 0
            while (segment < breaks.size && breaks[segment] <= column) segment++
            return segment
        }

        fun segmentStart(breaks: IntArray, segment: Int): Int =
            if (segment <= 0 || breaks.isEmpty()) 0 else breaks[(segment - 1).coerceAtMost(breaks.lastIndex)]

        fun segmentEnd(breaks: IntArray, segment: Int, length: Int): Int = breaks.getOrNull(segment) ?: length

        fun lastInRow(breaks: IntArray, segment: Int, length: Int): Int {
            val end = segmentEnd(breaks, segment, length)
            return if (end == length) end else max(segmentStart(breaks, segment), end - 1)
        }
    }
}

/** Every line a row of its own, as without word wrap. */
class LineRows(private val buffer: TextBuffer) : Rows {
    override val total: Int get() = buffer.lineCount
    override fun rowOf(line: Int): Int = line
    override fun lineAt(row: Int): Int = row.coerceIn(0, buffer.lineCount - 1)
    override fun breaks(line: Int): IntArray = NONE
    override fun indent(line: Int): Int = 0

    private companion object {
        val NONE = IntArray(0)
    }
}

/**
 * Lines wrapped at [width] cells as VS Code wraps them by default (`editor.wordWrap` on, its `simple` strategy: every
 * character a cell, a tab to its stop): a row breaks after a space or one of the characters VS Code breaks after, or
 * before one it breaks before, else, where a word is longer than a row, inside it; rows after a line's first keep its
 * indent (`wrappingIndent: same`) where that leaves room. Each line's breaks are kept, and told of each change,
 * the rows move with it: after a key only the lines it changed wrap again, and where the rows begin is summed again
 * from the first line whose rows moved. No line's text is kept here, so a huge text's lines stay packed.
 *
 * Told by [wrapped], a line longer than [LaidLine.LONG_LINE] wraps on a thread of its own, as the view draws on: until
 * it has, its rows are cut a row's characters at a time, and [wrapped] is called when its rows stand. Without it, every
 * line wraps where it is asked for.
 */
class WrapRows(private val buffer: TextBuffer, val width: Int, private val wrapped: (() -> Unit)? = null) : Rows, AutoCloseable {
    private var knownHints = arrayOfNulls<List<LineHint>>(0)
    private var hintsVersion = 0L

    override val version: Long
        get() {
            ensure()
            return hintsVersion
        }

    /** A long line wrapping on [LongLines.wrapper]: its text and hints, and once [done], its breaks. */
    private class LongWrap(val text: String, val hints: List<LineHint>) {
        var future: Work? = null
        var breaks: IntArray? = null

        @Volatile
        var done = false
    }

    // The long lines, wrapping or wrapped: what each was wrapped for, so a key in one moves its rows ([wrapAway]).
    private var long = arrayOfNulls<LongWrap>(0)

    // Where one key changed a line within it since the rows were last built, by line, so a long line's rows before
    // it stand and those after it move with it while the line wraps again ([wrapAway]). A line changed more than once
    // (several carets) is marked -1, and edits across lines forget them all: their rows are cut by length instead.
    private val editedAt = HashMap<Int, Edit>()

    /** A key's change within one line: from [column] on, the line [length] long before, wrapped at [breaks] then. */
    private class Edit(val column: Int, val length: Int, val breaks: IntArray?)
    private val arrived = AtomicInt(0)
    private var adopted = 0

    /** The hints in each line, which take cells as the text does; lines wrap again where theirs change. */
    var hints: Map<Int, List<LineHint>> = emptyMap()
        set(value) {
            if (field == value) return
            field = value
            hintsVersion++
            hintsChanged = true
        }
    private var hintsChanged = false

    // How many lines were wrapped with hints, at most: none, and a change need not look for them.
    private var hintedLines = 0

    // Each line's breaks, null where the line changed and wraps again; where rows begin, by line.
    private var lineBreaks = arrayOfNulls<IntArray>(0)
    private var starts = IntArray(1)

    // Whether the rows were built once; the lines changed since (all wrap again from [dirtyFrom] to [dirtyTo] where
    // their breaks are null), and the first line whose rows may begin elsewhere.
    private var built = false
    private var dirtyFrom = Int.MAX_VALUE
    private var dirtyTo = -1
    private var movedFrom = Int.MAX_VALUE

    // The buffer's revision as last told here: rows asked for while a change is still being told are built anew.
    private var heard = buffer.revision
    private var builtFor = -1L

    // Told of each change as it is made, so only the lines it touched wrap again: no line is compared with what it was.
    private val edits = buffer.listen(::moved)

    override val total: Int get() = ensure().let { starts[buffer.lineCount] }

    override fun rowOf(line: Int): Int {
        ensure()
        return starts[line.coerceIn(0, buffer.lineCount)]
    }

    override fun lineAt(row: Int): Int {
        ensure()
        // The last line beginning at or before the row.
        var low = 0
        var high = buffer.lineCount - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (starts[mid] <= row) low = mid else high = mid - 1
        }
        return low
    }

    override fun breaks(line: Int): IntArray {
        ensure()
        return lineBreaks[line]!!
    }

    override fun indent(line: Int): Int = indentOf(buffer.line(line))

    /** Moves the lines' rows with [change] and marks the lines it touched to wrap again. */
    private fun moved(change: TextChange) {
        val told = heard
        heard = buffer.revision
        // Rows asked for while this change was being told were built anew for it already.
        if (told == buffer.revision || !built) return
        if (buffer.revision != told + 1) {
            // A change made while another was being told: told here out of order, so the rows are built anew.
            built = false
            return
        }
        val first = change.start.line
        val oldEnd = change.oldEnd.line
        val newEnd = change.newEnd.line
        if (first == oldEnd && first == newEnd) {
            val length = buffer.lineLength(first) - change.insertedLength + change.removedLength
            editedAt[first] = if (first in editedAt) Edit(-1, 0, null) else Edit(change.start.column, length, lineBreaks[first])
        } else {
            editedAt.clear()
        }
        val delta = newEnd - oldEnd
        if (delta != 0) {
            val old = lineBreaks.size
            val count = old + delta
            // The lines after the first that the change took out: their long lines no longer wrap.
            for (line in first + 1..oldEnd) long[line]?.future?.cancel()
            lineBreaks = shifted(lineBreaks, arrayOfNulls(count), first, oldEnd, newEnd)
            knownHints = shifted(knownHints, arrayOfNulls(count), first, oldEnd, newEnd)
            long = shifted(long, arrayOfNulls(count), first, oldEnd, newEnd)
            starts = starts.copyOf(count + 1)
            movedFrom = minOf(movedFrom, first)
            // Lines marked below the change move with it.
            if (dirtyTo >= 0) {
                if (dirtyTo > oldEnd) dirtyTo += delta else if (dirtyTo >= first) dirtyTo = newEnd
                if (dirtyFrom > oldEnd) dirtyFrom += delta
            }
        }
        for (line in first..newEnd) lineBreaks[line] = null
        dirtyFrom = minOf(dirtyFrom, first)
        dirtyTo = maxOf(dirtyTo, newEnd)
    }

    /** [from]'s entries in [into], those after [oldEnd] moved to after [newEnd]; [first] and those before kept. */
    private fun <T> shifted(from: Array<T?>, into: Array<T?>, first: Int, oldEnd: Int, newEnd: Int): Array<T?> {
        from.copyInto(into, 0, 0, first + 1)
        from.copyInto(into, newEnd + 1, oldEnd + 1, from.size)
        return into
    }

    private fun ensure() {
        val came = arrived.load()
        if (builtFor == buffer.revision && adopted == came && !hintsChanged) return
        val count = buffer.lineCount
        if (!built || heard != buffer.revision || lineBreaks.size != count) {
            // Built anew: the first time, and where rows are asked for before a change is told.
            for (job in long) job?.future?.cancel()
            lineBreaks = arrayOfNulls(count)
            knownHints = arrayOfNulls(count)
            long = arrayOfNulls(count)
            starts = IntArray(count + 1)
            editedAt.clear()
            built = true
            heard = buffer.revision
            dirtyFrom = 0
            dirtyTo = count - 1
            movedFrom = 0
        }
        if ((hintsChanged || movedFrom < count) && (hintedLines > 0 || hints.isNotEmpty())) {
            // Hints are the map's by line number: lines hinted before (the few kept with hints) and those hinted now.
            var hinted = 0
            for (line in 0 until count) {
                val was = knownHints[line] ?: continue
                hinted++
                if (was != hints[line]?.takeIf { it.isNotEmpty() }) mark(line)
            }
            hintedLines = hinted
            for ((line, now) in hints) if (line in 0 until count && knownHints[line] != now.takeIf { it.isNotEmpty() }) mark(line)
        }
        hintsChanged = false
        if (adopted != came) {
            // A long line's rows stand now.
            adopted = came
            hintsVersion++
            for (line in 0 until count) {
                val job = long[line] ?: continue
                if (job.done && lineBreaks[line] != null && lineBreaks[line] !== job.breaks) {
                    lineBreaks[line] = job.breaks
                    movedFrom = minOf(movedFrom, line)
                }
            }
        }
        for (line in dirtyFrom..minOf(dirtyTo, count - 1)) {
            if (lineBreaks[line] != null) continue
            val text = buffer.line(line)
            val hinted = hints[line] ?: NO_HINTS
            val job = long[line]
            knownHints[line] = hinted.takeIf { it.isNotEmpty() }?.also { hintedLines++ }
            val breaks = if (job != null && job.done && job.hints == hinted && job.text == text) job.breaks!! else {
                job?.future?.cancel()
                long[line] = null
                if (wrapped != null && text.length > LaidLine.LONG_LINE) wrapAway(line, text, hinted, editedAt[line]) else breaksOf(text, hinted)
            }
            lineBreaks[line] = breaks
            // Before the first line that came or went, rows move only from a line whose count of them changed.
            if (line < movedFrom && starts[line + 1] - starts[line] != 1 + breaks.size) movedFrom = line
        }
        dirtyFrom = Int.MAX_VALUE
        dirtyTo = -1
        editedAt.clear()
        // Where rows begin is summed again from the first line whose rows moved.
        for (line in movedFrom until count) starts[line + 1] = starts[line] + 1 + lineBreaks[line]!!.size
        movedFrom = Int.MAX_VALUE
        builtFor = buffer.revision
    }

    private fun mark(line: Int) {
        lineBreaks[line] = null
        dirtyFrom = minOf(dirtyFrom, line)
        dirtyTo = maxOf(dirtyTo, line)
    }

    /**
     * Wraps the long line [line] on [LongLines.wrapper], giving its rows until then. Where one key changed it ([edited]:
     * from its column on, and how it was wrapped before): those rows, the breaks past the change
     * moved with it, as rows before a change wrap as they did, and so the rows do not jump at each key. Else a row's
     * characters each, surrogate pairs kept whole.
     */
    private fun wrapAway(line: Int, text: String, hinted: List<LineHint>, edited: Edit?): IntArray {
        val indent = indentOf(text)
        val job = LongWrap(text, hinted)
        long[line] = job
        job.future = LongLines.wrapper.submit {
            job.breaks = breaksOf(text, hinted)
            job.done = true
            arrived.incrementAndFetch()
            wrapped?.invoke()
        }
        val beforeBreaks = edited?.breaks
        if (beforeBreaks != null && beforeBreaks.isNotEmpty() && edited.column >= 0) {
            // How far the text after the change moved.
            val same = edited.column
            val delta = text.length - edited.length
            val out = IntArray(beforeBreaks.size)
            var count = 0
            for (b in beforeBreaks) {
                var moved = if (b <= same) b else b + delta
                if (moved in 1 until text.length && text[moved].isLowSurrogate()) moved++
                if (moved <= (if (count > 0) out[count - 1] else 0) || moved >= text.length) continue
                out[count++] = moved
            }
            return out.copyOf(count)
        }
        val rows = max(1, width - indent)
        val out = IntArray((text.length - 1) / rows + 1)
        var count = 0
        var at = width
        while (at < text.length) {
            if (text[at].isLowSurrogate()) at++
            if (at >= text.length) break
            out[count++] = at
            at += rows
        }
        return out.copyOf(count)
    }

    /** Lets go of the long lines still wrapping, as rows of another width take these rows' place. */
    override fun close() {
        edits.close()
        for (job in long) job?.future?.cancel()
    }

    private fun indentOf(text: String): Int {
        val indent = CodeActions.visualColumn(text, text.length - text.trimStart(' ', '\t').length)
        return if (indent * 2 < width) indent else 0
    }

    private fun breaksOf(text: String, hinted: List<LineHint>): IntArray {
        if (text.length + hinted.sumOf { it.cells } <= width && '\t' !in text) return NONE
        return wrap(text, width, indentOf(text), hinted)
    }

    companion object {
        private val NONE = IntArray(0)
        private val NO_HINTS = emptyList<LineHint>()

        // VS Code's `editor.wordWrapBreakAfterCharacters` and `wordWrapBreakBeforeCharacters`, as its defaults have them.
        private const val BREAK_AFTER = " \t})]?|/&.,;¢°′″‰℃、。｡､￠，．：；？！％・･ゝゞヽヾーァィゥェォッャュョヮヵヶぁぃぅぇぉっゃゅょゎゕゖㇰㇱㇲㇳㇴㇵㇶㇷㇸㇹㇺㇻㇼㇽㇾㇿ々〻ｧｨｩｪｫｬｭｮｯｰ”〉》」』】〕）］｝｣"
        private const val BREAK_BEFORE = "([{‘“〈《「『【〔（［｛｢£¥＄￡￥+＋"

        /** The columns [text] breaks at, rows [width] cells wide, those after the first [indent] cells in. */
        fun wrap(text: String, width: Int, indent: Int, hints: List<LineHint> = NO_HINTS): IntArray {
            if (width <= 0) return NONE
            val out = ArrayList<Int>()
            var rowStart = 0
            var room = width
            var cells = 0
            // The last place in the row a new one may begin, and how many cells the row holds before it.
            var lastBreak = -1
            var cellsAtBreak = 0
            var i = 0
            // Hints, each of cells before the text at its column: held as the text there is, not apart from it.
            var nextHint = 0
            var hintAt = -1
            var hintHere = 0
            while (i < text.length) {
                if (hintAt != i) {
                    hintAt = i
                    hintHere = 0
                    while (nextHint < hints.size && hints[nextHint].column <= i) hintHere += hints[nextHint++].cells
                    cells += hintHere
                }
                val c = text[i]
                val w = if (c == '\t') (CodeActions.TAB_SIZE - (cells % CodeActions.TAB_SIZE)) else if (c.isLowSurrogate()) 0 else 1
                if (i > rowStart && c in BREAK_BEFORE) {
                    lastBreak = i
                    cellsAtBreak = cells
                }
                if (cells + w > room && i > rowStart) {
                    // A space past the row's end hangs there, as VS Code lets it, and the next row begins after it.
                    if (c == ' ' || c == '\t') {
                        if (i + 1 < text.length) {
                            out += i + 1
                            rowStart = i + 1
                            room = width - indent
                            cells = 0
                            lastBreak = -1
                        }
                        i++
                        continue
                    }
                    // The row is full: it ends where a row may, or here, inside a word too long for one; the characters
                    // after the break, counted already, begin the next.
                    val at = if (lastBreak > rowStart) lastBreak else i
                    out += at
                    cells = if (at == lastBreak) cells - cellsAtBreak else hintHere
                    rowStart = at
                    room = width - indent
                    lastBreak = -1
                    continue
                }
                cells += w
                i++
                if (c in BREAK_AFTER && i < text.length) {
                    lastBreak = i
                    cellsAtBreak = cells
                }
            }
            return if (out.isEmpty()) NONE else out.toIntArray()
        }
    }
}
