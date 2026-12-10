package ditto.ide.code

/**
 * Values kept by line in [columns] columns, moving with their lines as lines are put in and taken out: held in chunks
 * of about [CHUNK] lines, each column of a chunk kept only where it holds a value, so a huge text's lines cost nothing
 * until a value is set, and putting a line in moves one chunk's values, not every line's after it. Each chunk carries a
 * [stamp], for a holder that lets values go by how long ago they were used.
 */
internal class LineTable(private val columns: Int) {
    private class Chunk(var count: Int, val values: Array<Array<Any?>?>) {
        var stamp = 0L

        fun column(c: Int): Array<Any?> = values[c] ?: arrayOfNulls<Any?>(maxOf(count, CHUNK)).also { values[c] = it }

        fun ensure(capacity: Int) {
            for (c in values.indices) values[c]?.let { if (it.size < capacity) values[c] = it.copyOf(maxOf(capacity, it.size + it.size / 2)) }
        }
    }

    private val chunks = ArrayList<Chunk>()

    // Each chunk's first line, worked out again after lines are put in or taken out, before it is next read.
    private var firsts = IntArray(0)
    private var known = true

    /** How many lines there are. */
    var size = 0
        private set

    // The chunk found last: lines are mostly asked for near the one before.
    private var last = 0

    private fun know() {
        if (known) return
        if (firsts.size < chunks.size) firsts = IntArray(chunks.size + chunks.size / 2 + 4)
        var at = 0
        for (c in chunks.indices) {
            firsts[c] = at
            at += chunks[c].count
        }
        known = true
    }

    /** The chunk line [line] is in: [line] must be below [size]. */
    private fun chunkOf(line: Int): Int {
        know()
        val guess = last
        if (guess < chunks.size && line >= firsts[guess] && line < firsts[guess] + chunks[guess].count) return guess
        var low = 0
        var high = chunks.size - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (firsts[middle] <= line) low = middle else high = middle - 1
        }
        last = low
        return low
    }

    /** Line [line]'s value in column [column], or null; null too past the last line. */
    operator fun get(column: Int, line: Int): Any? {
        if (line < 0 || line >= size) return null
        val c = chunkOf(line)
        return chunks[c].values[column]?.get(line - firsts[c])
    }

    /** Sets line [line]'s value in column [column]. */
    operator fun set(column: Int, line: Int, value: Any?) {
        if (line < 0 || line >= size) throw IndexOutOfBoundsException("line $line of $size")
        val c = chunkOf(line)
        val chunk = chunks[c]
        if (value == null && chunk.values[column] == null) return
        chunk.column(column)[line - firsts[c]] = value
    }

    /** The stamp of the chunk holding [line]. */
    fun stamp(line: Int): Long = chunks[chunkOf(line)].stamp

    /** Stamps the chunk holding [line] with [stamp]. */
    fun touch(line: Int, stamp: Long) {
        chunks[chunkOf(line)].stamp = stamp
    }

    /** How many chunks there are, and each one's first line, size and stamp, for a holder that lets values go. */
    val chunkCount: Int get() = chunks.size

    fun chunkFirst(chunk: Int): Int {
        know()
        return firsts[chunk]
    }

    fun chunkSize(chunk: Int): Int = chunks[chunk].count

    fun chunkStamp(chunk: Int): Long = chunks[chunk].stamp

    /** Whether chunk [chunk] keeps any value in column [column]. */
    fun holds(chunk: Int, column: Int): Boolean = chunks[chunk].values[column] != null

    /** Lets go of every value chunk [chunk] keeps in column [column]. */
    fun drop(chunk: Int, column: Int) {
        chunks[chunk].values[column] = null
    }

    /** Puts [count] lines in before line [at], with no values. */
    fun insert(at: Int, count: Int) {
        if (count <= 0) return
        if (at < 0 || at > size) throw IndexOutOfBoundsException("line $at of $size")
        if (chunks.isEmpty() || at == size && chunks.last().count >= CHUNK) {
            // At the end, past a full chunk: new chunks.
            var left = count
            while (left > 0) {
                val n = minOf(left, CHUNK)
                chunks += Chunk(n, arrayOfNulls(columns))
                left -= n
            }
        } else {
            val c = if (at == size) chunks.size - 1 else chunkOf(at)
            know()
            val chunk = chunks[c]
            val offset = at - firsts[c]
            val total = chunk.count + count
            chunk.ensure(total)
            for (values in chunk.values) if (values != null) {
                System.arraycopy(values, offset, values, offset + count, chunk.count - offset)
                java.util.Arrays.fill(values, offset, offset + count, null)
            }
            chunk.count = total
            if (total > 2 * CHUNK) split(c)
        }
        size += count
        known = false
    }

    /** Cuts chunk [c] into chunks of [CHUNK] lines. */
    private fun split(c: Int) {
        val chunk = chunks[c]
        val pieces = ArrayList<Chunk>()
        var from = 0
        while (from < chunk.count) {
            val n = minOf(CHUNK, chunk.count - from)
            val values = arrayOfNulls<Array<Any?>?>(columns)
            for (k in 0 until columns) chunk.values[k]?.let { source ->
                val part = arrayOfNulls<Any?>(CHUNK)
                System.arraycopy(source, from, part, 0, n)
                if (part.any { it != null }) values[k] = part
            }
            pieces += Chunk(n, values).also { it.stamp = chunk.stamp }
            from += n
        }
        chunks.removeAt(c)
        chunks.addAll(c, pieces)
        known = false
    }

    /** Takes out [count] lines from line [at] on, with their values. */
    fun remove(at: Int, count: Int) {
        if (count <= 0) return
        if (at < 0 || at + count > size) throw IndexOutOfBoundsException("lines $at to ${at + count} of $size")
        var c = chunkOf(at)
        var offset = at - firsts[c]
        var left = count
        while (left > 0) {
            val chunk = chunks[c]
            val n = minOf(left, chunk.count - offset)
            for (values in chunk.values) if (values != null) {
                System.arraycopy(values, offset + n, values, offset, chunk.count - offset - n)
                java.util.Arrays.fill(values, chunk.count - n, chunk.count, null)
            }
            chunk.count -= n
            left -= n
            if (chunk.count == 0) chunks.removeAt(c) else c++
            offset = 0
        }
        size -= count
        known = false
        // A chunk left small is joined to a neighbour, so edits never leave the lines in many small chunks.
        if (chunks.isEmpty()) return
        val k = if (at < size) chunkOf(at) else chunks.size - 1
        join(k)
        if (k > 0) join(k - 1)
    }

    /** Joins chunk [c] and the one after it where both are small. */
    private fun join(c: Int) {
        if (c + 1 >= chunks.size) return
        val a = chunks[c]
        val b = chunks[c + 1]
        if (a.count >= CHUNK / 4 && b.count >= CHUNK / 4 || a.count + b.count > CHUNK) return
        val total = a.count + b.count
        val values = arrayOfNulls<Array<Any?>?>(columns)
        for (k in 0 until columns) if (a.values[k] != null || b.values[k] != null) {
            val joined = arrayOfNulls<Any?>(CHUNK)
            a.values[k]?.let { System.arraycopy(it, 0, joined, 0, a.count) }
            b.values[k]?.let { System.arraycopy(it, 0, joined, a.count, b.count) }
            values[k] = joined
        }
        chunks[c] = Chunk(total, values).also { it.stamp = maxOf(a.stamp, b.stamp) }
        chunks.removeAt(c + 1)
        known = false
    }

    /** Lets go of every line's value in [column]. */
    fun clear(column: Int) {
        for (chunk in chunks) chunk.values[column] = null
    }

    /** Sets lines [from] until [to] in [column] to no value. */
    fun clear(column: Int, from: Int, to: Int) {
        var line = from
        while (line < to) {
            val c = chunkOf(line)
            val first = firsts[c]
            val end = minOf(to, first + chunks[c].count)
            chunks[c].values[column]?.let { java.util.Arrays.fill(it, line - first, end - first, null) }
            line = end
        }
    }

    companion object {
        const val CHUNK = 4096
    }
}
