package ditto.ide.table

import ditto.ide.code.TextBuffer
import ditto.ide.code.TextChange

/**
 * Where each record of a [buffer] of [format] begins, by line: one a line, except where a quoted value holds line
 * breaks. Made once by reading every line, then kept by each edit reading only the records it touched, so a key costs
 * the same in a file of a million rows as in one of ten. An empty last line (the file's closing line break, or an empty file) is no record.
 */
class RecordIndex(val buffer: TextBuffer, format: DelimitedFormat) : AutoCloseable {
    var format: DelimitedFormat = format
        set(value) {
            field = value
            reader = DelimitedReader(value)
            rebuild()
        }

    var reader = DelimitedReader(format)
        private set

    private var starts = IntArray(0)

    /** How many records there are. */
    var size: Int = 0
        private set

    /** Counts the changes to which records there are, as rows come and go. */
    var revision: Long = 0
        private set

    /** Told of records that came or went: from record [from], [removed] gone and [inserted] in their place. */
    private val listeners = ArrayList<(from: Int, removed: Int, inserted: Int) -> Unit>()

    fun listen(listener: (from: Int, removed: Int, inserted: Int) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    private val subscription = buffer.listen(::edited)

    init {
        rebuild()
    }

    /** The line record [record] begins on. */
    fun firstLine(record: Int): Int = starts[record]

    /** The line record [record] ends on. */
    fun lastLine(record: Int): Int = if (record + 1 < size) starts[record + 1] - 1 else lastRecordLine()

    /** The record the line [line] is part of. */
    fun recordAt(line: Int): Int {
        if (size == 0) return 0
        val at = java.util.Arrays.binarySearch(starts, 0, size, line)
        return (if (at >= 0) at else -at - 2).coerceIn(0, size - 1)
    }

    /** Record [record]'s values. */
    fun values(record: Int): Array<String> = reader.values(buffer::line, firstLine(record), lastLine(record))

    /** Record [record]'s value in column [column], or null where it has fewer. */
    fun value(record: Int, column: Int): String? = reader.value(buffer::line, firstLine(record), lastLine(record), column)

    /** Record [record]'s values and where each field lies. */
    fun spans(record: Int) = reader.spans(buffer::line, firstLine(record), lastLine(record))

    /** The records as they stand, to read off the UI thread while the text goes on being edited. */
    fun snapshot(): RecordsSnapshot = RecordsSnapshot(buffer.snapshot(), starts.copyOf(size), size, lastRecordLine(), reader)

    /** The last line a record may end on: the last, or the one before it where the last is the file's closing line break. */
    private fun lastRecordLine(): Int {
        val last = buffer.lineCount - 1
        return if (buffer.lineLength(last) == 0) last - 1 else last
    }

    /** Reads every line again. */
    fun rebuild() {
        val before = size
        val made = IntBuilder(maxOf(16, buffer.lineCount))
        scan(0, lastRecordLine(), made, stopAt = null, readAhead = lastRecordLine())
        starts = made.array
        size = made.size
        revision++
        listeners.toList().forEach { it(0, before, size) }
    }

    /**
     * Adds to [out] the records beginning from [from] (a record's first line) to [to]; given [stopAt], stops at the
     * first record boundary it reports as already known, and gives that line, else -1.
     */
    private fun scan(from: Int, to: Int, out: IntBuilder, stopAt: ((Int) -> Boolean)?, readAhead: Int = from): Int {
        // Many lines to read (a change to a whole large file): how each ends, from either state, read side by side first.
        val ahead = if (readAhead - from >= PARALLEL_LINES) quoteEnds(from, minOf(readAhead, to)) else null
        var line = from
        var inQuotes = false
        while (line <= to) {
            if (!inQuotes) {
                if (stopAt != null && line != from && stopAt(line)) return line
                out += line
            }
            // Read ahead from outside quotes, which most lines begin in; a line begun inside them is read here.
            inQuotes = if (ahead != null && !inQuotes && line - from < ahead.size) {
                ahead[line - from].toInt() == 1
            } else {
                reader.endsInQuotes(buffer.line(line), inQuotes)
            }
            line++
        }
        return -1
    }

    /**
     * For each line from [from] to [to], whether it ends inside quotes when begun outside them (1, else 0), read on
     * every core: what a line holds is all its ending needs, so the lines read in any order.
     */
    private fun quoteEnds(from: Int, to: Int): ByteArray {
        val out = ByteArray(to - from + 1)
        val chunks = (out.size + PARALLEL_CHUNK - 1) / PARALLEL_CHUNK
        // A view of the lines for each core: each finds its next line from the one before, as one reader does.
        val views = Array(chunks) { buffer.snapshot() }
        java.util.stream.IntStream.range(0, chunks).parallel().forEach { chunk ->
            val lines = views[chunk]
            for (i in chunk * PARALLEL_CHUNK until minOf(out.size, (chunk + 1) * PARALLEL_CHUNK)) {
                val line = lines[from + i]
                out[i] = if (reader.endsInQuotes(line, false)) 1 else 0
            }
        }
        return out
    }

    private fun edited(change: TextChange) {
        if (size == 0) return rebuild()
        val delta = change.lineDelta
        val first = recordAt(change.start.line)
        // Old records from the first beginning after the edit, as the text now has their lines.
        var after = first + 1
        while (after < size && starts[after] <= change.oldEnd.line) after++
        val made = IntBuilder(16)
        val to = lastRecordLine()
        var tail = after
        val resumed = scan(starts[first], to, made, { line ->
            if (line <= change.newEnd.line) return@scan false
            while (tail < size && starts[tail] + delta < line) tail++
            tail < size && starts[tail] + delta == line
        }, readAhead = change.newEnd.line)
        val kept = if (resumed < 0) size else tail
        val removed = kept - first
        val inserted = made.size
        if (inserted == removed) {
            // As many records as before: kept in place, those after moved by the lines the edit added or took.
            System.arraycopy(made.array, 0, starts, first, inserted)
            if (delta != 0) for (i in kept until size) starts[i] += delta
        } else {
            val next = IntArray(first + inserted + (size - kept))
            System.arraycopy(starts, 0, next, 0, first)
            System.arraycopy(made.array, 0, next, first, inserted)
            for (i in kept until size) next[first + inserted + i - kept] = starts[i] + delta
            starts = next
            size = next.size
        }
        if (removed != inserted || removed != 1) {
            revision++
            listeners.toList().forEach { it(first, removed, inserted) }
        }
    }

    override fun close() = subscription.close()

    private class IntBuilder(capacity: Int) {
        var array = IntArray(capacity)
        var size = 0
        operator fun plusAssign(value: Int) {
            if (size == array.size) array = array.copyOf(array.size * 2)
            array[size++] = value
        }
    }

    private companion object {
        /** How many lines a scan reads before it reads them side by side. */
        const val PARALLEL_LINES = 32_768

        /** How many lines one core reads at a time. */
        const val PARALLEL_CHUNK = 8_192
    }
}
