package ditto.ide.code

import kotlinx.coroutines.ensureActive

/**
 * A text read through its [lines], joined by `\n`, with no copy of it made: what reads a huge file's text whole off the
 * interface's thread (the fold pass) reads it where it lies. Reading in order costs as a [String] does; a jump finds its
 * line by search. Not for more than one thread at a time. Where [job] is given, a read made once it is cancelled throws
 * [kotlinx.coroutines.CancellationException], so a pass over a text that has changed since stops where it is.
 */
class LinesText private constructor(val lines: List<String>, override val length: Int, private val job: kotlinx.coroutines.Job?, given: IntArray?) : CharSequence {
    constructor(lines: List<String>, length: Int, job: kotlinx.coroutines.Job? = null) : this(lines, length, job, null)

    // A text buffer's snapshot: read a packed block at a time, its lines' lengths read without a string made for each.
    private val blocks = lines as? TextBuffer.Lines

    /** Where each line starts. */
    val starts: IntArray = given ?: IntArray(lines.size).also { starts ->
        var at = 0
        for (i in lines.indices) {
            starts[i] = at
            at += (blocks?.lengthOf(i) ?: lines[i].length) + 1
        }
    }

    /** The same text, to read on another thread: its lines' starts shared, its place its own. */
    fun reader(): LinesText = LinesText(lines, length, job, starts)

    // The line last read, and where it starts and ends (its `\n`).
    private var line = 0
    private var start = 0
    private var end = if (lines.isEmpty()) 0 else lines[0].length
    private var current = if (lines.isEmpty()) "" else lines[0]

    override fun get(index: Int): Char {
        if (index < start || index > end || index >= length) move(index)
        return if (index == end) '\n' else current[index - start]
    }

    // Lines moved to, counted to look at the job now and then.
    private var moves = 0

    private fun move(index: Int) {
        if (index !in 0 until length) throw IndexOutOfBoundsException("$index of $length")
        if (job != null && ++moves and 1023 == 0) job.ensureActive()
        var to = line + 1
        if (to >= lines.size || index < starts[to] || to + 1 < lines.size && index >= starts[to + 1]) to = lineOf(index)
        val b = blocks?.blockOf(to)
        val packed = if (b == null) null else blocks!!.packedText(b)
        if (packed != null) {
            // The whole block at once: its lines and the breaks between them; [line] its last. A thousand lines a
            // move, so the job is looked at each.
            job?.ensureActive()
            val first = blocks!!.firsts[b!!]
            line = first + blocks.blocks[b].count - 1
            current = packed
            start = starts[first]
        } else {
            line = to
            current = lines[to]
            start = starts[to]
        }
        end = start + current.length
    }

    /** The line [offset] is on. */
    fun lineOf(offset: Int): Int {
        val found = starts.search(offset)
        return if (found >= 0) found else -found - 2
    }

    /** The line and column of [offset], clamped to the text, matching [TextBuffer.placeOf]. */
    fun placeOf(offset: Int): Place {
        if (starts.isEmpty()) return Place.START
        val at = offset.coerceIn(0, length)
        val l = lineOf(at).coerceIn(0, starts.lastIndex)
        return Place(l, at - starts[l])
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (startIndex == endIndex) return ""
        if (startIndex >= start && endIndex <= end) return current.substring(startIndex - start, endIndex - start)
        val out = StringBuilder(endIndex - startIndex)
        for (i in startIndex until endIndex) out.append(get(i))
        return out.toString()
    }

    override fun toString(): String = joined(lines, length)

    /** Throws [kotlinx.coroutines.CancellationException] once [job] is cancelled: for readers of [lines] on other threads. */
    fun ensureActive() {
        job?.ensureActive()
    }

    /**
     * Visits each contiguous [String] chunk (whole packed 1,024-line blocks when backed by [TextBuffer.Lines], else
     * individual lines) with its starting document offset, without slicing per-line strings. Stops if [each] returns false.
     */
    internal inline fun forEachChunk(each: (baseOffset: Int, chunk: String) -> Boolean) {
        val packedBlocks = blocks
        if (packedBlocks != null) {
            for (b in packedBlocks.blocks.indices) {
                ensureActive()
                val first = packedBlocks.firsts[b]
                val packed = packedBlocks.packedText(b)
                if (packed != null) {
                    if (!each(starts[first], packed)) return
                } else {
                    val block = packedBlocks.blocks[b]
                    for (j in 0 until block.count) {
                        if (!each(starts[first + j], block.line(j))) return
                    }
                }
            }
            return
        }
        var lineStart = 0
        var count = 0
        for (l in lines) {
            if ((++count and 1023) == 0) ensureActive()
            if (!each(lineStart, l)) return
            lineStart += l.length + 1
        }
    }
}

/** Where each line of [text] starts: a [LinesText]'s own, else counted. */
fun lineStarts(text: CharSequence): IntArray {
    if (text is LinesText) return text.starts
    var count = 1
    for (i in 0 until text.length) if (text[i] == '\n') count++
    val starts = IntArray(count)
    var line = 1
    for (i in 0 until text.length) if (text[i] == '\n') starts[line++] = i + 1
    return starts
}
