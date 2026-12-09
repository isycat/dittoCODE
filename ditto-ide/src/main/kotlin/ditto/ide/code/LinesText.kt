package ditto.ide.code

import kotlinx.coroutines.ensureActive

/**
 * A text read through its [lines], joined by `\n`, with no copy of it made: what reads a huge file's text whole off the
 * interface's thread (the fold pass) reads it where it lies. Reading in order costs as a [String] does; a jump finds its
 * line by search. Not for more than one thread at a time. Where [job] is given, a read made once it is cancelled throws
 * [kotlinx.coroutines.CancellationException], so a pass over a text that has changed since stops where it is.
 */
class LinesText(internal val lines: List<String>, override val length: Int, private val job: kotlinx.coroutines.Job? = null) : CharSequence {
    /** Where each line starts. */
    val starts: IntArray = IntArray(lines.size).also { starts ->
        var at = 0
        for (i in lines.indices) {
            starts[i] = at
            at += lines[i].length + 1
        }
    }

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
        line = to
        current = lines[to]
        start = starts[to]
        end = start + current.length
    }

    /** The line [offset] is on. */
    fun lineOf(offset: Int): Int {
        val found = starts.binarySearch(offset)
        return if (found >= 0) found else -found - 2
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        val out = StringBuilder(endIndex - startIndex)
        for (i in startIndex until endIndex) out.append(get(i))
        return out.toString()
    }

    override fun toString(): String = joined(lines, length)

    /** Throws [kotlinx.coroutines.CancellationException] once [job] is cancelled: for readers of [lines] on other threads. */
    internal fun ensureActive() {
        job?.ensureActive()
    }
}

/** Where each line of [text] starts: a [LinesText]'s own, else counted. */
internal fun lineStarts(text: CharSequence): IntArray {
    if (text is LinesText) return text.starts
    var count = 1
    for (i in 0 until text.length) if (text[i] == '\n') count++
    val starts = IntArray(count)
    var line = 1
    for (i in 0 until text.length) if (text[i] == '\n') starts[line++] = i + 1
    return starts
}
