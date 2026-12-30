package ditto.ide.code

/**
 * [base]'s rows with a row of its own above each of [lines] that shows, as IntelliJ's block inlays stand above a line
 * (its code vision's "N usages"): the row holds no text, so carets step over it, and a line's [rowOf] is still its
 * text's first row, its block row the one before. A line [base] hides (folded away) shows no block row.
 *
 * Every question costs a search over the block rows, never a walk over the lines: a line's row is its base row and the
 * block rows at or above it; the shown block rows are worked out again only as [lines], the text or [base]'s rows change,
 * by one pass over them.
 */
class BlockRows(private val buffer: TextBuffer, val base: Rows) : Rows {
    /** The lines with a block row above them, in order, each once. */
    var lines: IntArray = NONE
        set(value) {
            if (field.contentEquals(value)) return
            field = value
            blocksVersion++
        }
    private var blocksVersion = 0L

    // The lines whose block row shows, in order: those of [lines] in the text that the base does not hide.
    private var shown = NONE
    private var builtRevision = -1L
    private var builtBaseVersion = Long.MIN_VALUE
    private var builtBlocksVersion = -1L

    private fun ensure(): IntArray {
        val revision = buffer.revision
        val baseVersion = base.version
        if (builtRevision == revision && builtBaseVersion == baseVersion && builtBlocksVersion == blocksVersion) return shown
        builtRevision = revision
        builtBaseVersion = baseVersion
        builtBlocksVersion = blocksVersion
        val count = buffer.lineCount
        var size = 0
        val out = IntArray(lines.size)
        for (line in lines) if (line in 0 until count && !base.hidden(line) && (size == 0 || out[size - 1] < line)) out[size++] = line
        shown = if (size == out.size) out else out.copyOf(size)
        return shown
    }

    /** How many shown block rows stand above lines at or before [line]. */
    private fun blocksTo(line: Int): Int {
        val shown = ensure()
        var low = 0
        var high = shown.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (shown[mid] <= line) low = mid + 1 else high = mid
        }
        return low
    }

    /** How many block rows lie before [row], twice over, and one more where [row] is one itself: no pair made per question. */
    private fun blocksAt(row: Int): Int {
        val shown = ensure()
        // The block row of shown[i] is the base row of its line, below the i block rows before it.
        var low = 0
        var high = shown.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (base.rowOf(shown[mid]) + mid <= row) low = mid + 1 else high = mid
        }
        val on = low > 0 && base.rowOf(shown[low - 1]) + low - 1 == row
        return if (on) (low - 1) * 2 + 1 else low * 2
    }

    override val version: Long get() = base.version * 31 + blocksVersion

    override val total: Int get() = base.total + ensure().size

    override fun above(line: Int): Int {
        val shown = ensure()
        return if (shown.search(line) >= 0) 1 else 0
    }

    override fun rowOf(line: Int): Int = base.rowOf(line) + blocksTo(line.coerceAtMost(buffer.lineCount - 1))

    override fun lineAt(row: Int): Int {
        val at = blocksAt(row)
        if (at and 1 == 1) return ensure()[at shr 1]
        return base.lineAt(row - (at shr 1))
    }


    override fun breaks(line: Int): IntArray = base.breaks(line)
    override fun indent(line: Int): Int = base.indent(line)
    override fun hidden(line: Int): Boolean = base.hidden(line)
    override fun segmentOf(place: Place): Int = base.segmentOf(place)
    override fun segmentStart(line: Int, segment: Int): Int = base.segmentStart(line, segment)
    override fun segmentEnd(line: Int, segment: Int, length: Int): Int = base.segmentEnd(line, segment, length)
    override fun lastInRow(buffer: TextBuffer, line: Int, segment: Int): Int = base.lastInRow(buffer, line, segment)
    override fun xOf(buffer: TextBuffer, place: Place): Int = base.xOf(buffer, place)
    override fun home(buffer: TextBuffer, place: Place): Place = base.home(buffer, place)
    override fun end(buffer: TextBuffer, place: Place): Place = base.end(buffer, place)
    override fun horizontal(buffer: TextBuffer, place: Place, right: Boolean, word: Boolean): Place? = base.horizontal(buffer, place, right, word)

    /**
     * [rows] rows down (up where negative) as they show, a block row stepped over to the text beyond it, then as [base]
     * steps: a page goes as far as the rows in sight, a caret never stands on a block row.
     */
    override fun step(buffer: TextBuffer, place: Place, rows: Int, x: Int): Place {
        val from = rowOf(place.line) + segmentOf(place)
        var target = from + rows
        if (target in 0 until total && blocksAt(target) and 1 == 1) target += if (rows < 0) -1 else 1
        if (target < 0) return Place.START
        if (target >= total) return buffer.end
        val baseFrom = base.rowOf(place.line) + base.segmentOf(place)
        return base.step(buffer, place, target - (blocksAt(target) shr 1) - baseFrom, x)
    }

    private companion object {
        val NONE = IntArray(0)
    }
}
