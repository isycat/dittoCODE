package ditto.ide.code

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * Things placed in a text, each from a start to an end (a problem's range; a hint's place; a usage count's declaration
 * and its name), kept in order of where they start, that move with each edit as IntelliJ's range markers do: those on
 * the lines it touched one by one, those after it all together, by a Fenwick tree over their lines. An edit costs in
 * step with the things near it, not with them all, and the view asks only for those on the lines it shows.
 */
class Anchored<T> private constructor(
    private val items: Array<Any?>,
    private val startOf: (T) -> Place,
    private val endOf: (T) -> Place,
    private val placed: (T, Place, Place) -> T,
) {
    private val count = items.size
    private val startLines = IntArray(count)
    private val startColumns = IntArray(count)
    private val endLines = IntArray(count)
    private val endColumns = IntArray(count)
    private val shifts = IntArray(count + 1)
    private val gone = BooleanArray(count)

    // The most lines any one spans: those starting so far before an edit may still reach it.
    private var reach = 0

    /** How many there are, those an edit took away not counted. */
    var size = count
        private set

    /** Counts the edits that moved them, read in a snapshot, so what is drawn from them is drawn again. */
    var version by mutableIntStateOf(0)
        private set

    init {
        for (i in 0 until count) {
            @Suppress("UNCHECKED_CAST") val item = items[i] as T
            val start = startOf(item)
            val end = maxOf(start, endOf(item))
            startLines[i] = start.line
            startColumns[i] = start.column
            endLines[i] = end.line
            endColumns[i] = end.column
            reach = maxOf(reach, end.line - start.line)
        }
    }

    private fun shiftOf(i: Int): Int {
        var sum = 0
        var k = i + 1
        while (k > 0) {
            sum += shifts[k]
            k -= k and -k
        }
        return sum
    }

    private fun shiftFrom(i: Int, by: Int) {
        var k = i + 1
        while (k <= count) {
            shifts[k] += by
            k += k and -k
        }
    }

    private fun startLine(i: Int) = startLines[i] + shiftOf(i)

    /** The first starting on [line] or after it, from [from] onwards. */
    private fun firstFrom(line: Int, from: Int = 0): Int {
        var low = from
        var high = count
        while (low < high) {
            val middle = (low + high) ushr 1
            if (startLine(middle) < line) low = middle + 1 else high = middle
        }
        return low
    }

    @Suppress("UNCHECKED_CAST")
    private fun at(i: Int, shift: Int): T =
        placed(items[i] as T, Place(startLines[i] + shift, startColumns[i]), Place(endLines[i] + shift, endColumns[i]))

    /**
     * Moves them with [change], made to the text: those it touched to where [TextChange.map] puts their ends, those
     * after it by the lines it put in or took away; those [goes] says went with it are taken away.
     */
    fun edited(change: TextChange, goes: (T, Place, Place) -> Boolean = { _, _, _ -> false }) {
        if (count == 0) return
        val from = firstFrom(change.start.line - reach)
        val to = firstFrom(change.oldEnd.line + 1)
        for (i in from until to) {
            val shift = shiftOf(i)
            val start = Place(startLines[i] + shift, startColumns[i])
            val end = Place(endLines[i] + shift, endColumns[i])
            if (end < change.start) continue
            @Suppress("UNCHECKED_CAST")
            if (!gone[i] && goes(items[i] as T, start, end)) {
                gone[i] = true
                size--
            }
            // Those gone move too, so all stand in order for the searches over them.
            val movedStart = change.map(start)
            val movedEnd = maxOf(movedStart, change.map(end))
            startLines[i] = movedStart.line - shift
            startColumns[i] = movedStart.column
            endLines[i] = movedEnd.line - shift
            endColumns[i] = movedEnd.column
            reach = maxOf(reach, movedEnd.line - movedStart.line)
        }
        if (change.lineDelta != 0 && to < count) shiftFrom(to, change.lineDelta)
        version++
    }

    /** Those on lines [from] to [to], in order of where they start: starting on them, or before and reaching them. */
    fun on(from: Int, to: Int): List<T> {
        val out = ArrayList<T>()
        var i = firstFrom(from - reach)
        while (i < count) {
            val shift = shiftOf(i)
            if (startLines[i] + shift > to) break
            if (!gone[i] && endLines[i] + shift >= from) out += at(i, shift)
            i++
        }
        return out
    }

    // Where the last [startingOn] left off, so lines asked for in order (a pass over the lines) cost a step each.
    private var cursorVersion = -1
    private var cursorLine = 0
    private var cursorIndex = 0

    /** Those starting on [line], in order across it. */
    fun startingOn(line: Int): List<T> {
        if (size == 0) return emptyList()
        var i = if (cursorVersion == version && line >= cursorLine && line - cursorLine <= 64) cursorIndex else firstFrom(line)
        var shift = if (i < count) shiftOf(i) else 0
        while (i < count && startLines[i] + shift < line) {
            i++
            if (i < count) shift = shiftOf(i)
        }
        cursorVersion = version
        cursorLine = line
        cursorIndex = i
        var out: ArrayList<T>? = null
        while (i < count && startLines[i] + shift == line) {
            if (!gone[i]) (out ?: ArrayList<T>(2).also { out = it }) += at(i, shift)
            i++
            if (i < count) shift = shiftOf(i)
        }
        return out ?: emptyList()
    }

    /** The lines they start on, in order, each once. */
    fun lines(): IntArray {
        val out = IntArray(size)
        var n = 0
        for (i in 0 until count) {
            if (gone[i]) continue
            val line = startLines[i] + shiftOf(i)
            if (n == 0 || out[n - 1] != line) out[n++] = line
        }
        return if (n == out.size) out else out.copyOf(n)
    }

    /** Those starting on lines [from] to [to], in order of where they start. */
    fun startingIn(from: Int, to: Int): List<T> {
        if (size == 0 || from > to) return emptyList()
        val out = ArrayList<T>()
        var i = firstFrom(from)
        while (i < count) {
            val shift = shiftOf(i)
            if (startLines[i] + shift > to) break
            if (!gone[i]) out += at(i, shift)
            i++
        }
        return out
    }

    /**
     * Walks items in order of where they start; [action] receives each item's start line and value and returns the
     * next start line to jump to (`<= line` advances by one item, `> line` skips ahead via binary search).
     */
    fun forEachStarting(action: (Int, T) -> Int) {
        var i = 0
        while (i < count) {
            if (gone[i]) {
                i++
                continue
            }
            val shift = shiftOf(i)
            val line = startLines[i] + shift
            val next = action(line, at(i, shift))
            if (next <= line) {
                i++
            } else {
                val probe = i + 1
                i = if (probe < count && startLine(probe) >= next) probe else firstFrom(next, probe)
            }
        }
    }

    /** Whether any item (not taken away) satisfies [predicate]. */
    fun any(predicate: (T) -> Boolean): Boolean {
        for (i in 0 until count) if (!gone[i] && predicate(at(i, shiftOf(i)))) return true
        return false
    }

    /** Each of them, in order of where they start: a pass over them all, for what shows them all (a scrollbar's ticks). */
    fun forEach(action: (T) -> Unit) {
        for (i in 0 until count) if (!gone[i]) action(at(i, shiftOf(i)))
    }

    fun toList(): List<T> = ArrayList<T>(size).also { list -> forEach { list += it } }

    companion object {
        private val NONE = Anchored<Any?>(emptyArray(), { Place.START }, { Place.START }) { it, _, _ -> it }

        /** None at all. */
        @Suppress("UNCHECKED_CAST")
        fun <T> none(): Anchored<T> = NONE as Anchored<T>

        /** [items] placed by [startOf] and [endOf], given back placed where they now stand by [placed]. */
        fun <T> of(items: List<T>, startOf: (T) -> Place, endOf: (T) -> Place, placed: (T, Place, Place) -> T): Anchored<T> {
            val sorted = items.sortedWith { a, b -> startOf(a).compareTo(startOf(b)) }
            return Anchored(Array(sorted.size) { sorted[it] }, startOf, endOf, placed)
        }
    }
}
