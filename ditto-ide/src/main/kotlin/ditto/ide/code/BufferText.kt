package ditto.ide.code

/**
 * [buffer]'s text as it stands, read in place: lines joined by `\n`, with no copy of the whole text made, and none kept
 * after a change. Reading in order costs as a [String] does; a jump finds its line by the buffer's search. For the
 * thread that changes the buffer.
 */
class BufferText(private val buffer: TextBuffer) : CharSequence {
    // The line last read, where it starts and ends (its `\n`), as of [revision].
    private var revision = -1L
    private var line = 0
    private var start = 0
    private var end = -1
    private var current = ""

    override val length: Int get() = buffer.length

    override fun get(index: Int): Char {
        if (revision != buffer.revision || index < start || index > end || index >= buffer.length) move(index)
        return if (index == end) '\n' else current[index - start]
    }

    private fun move(index: Int) {
        if (index !in 0 until buffer.length) throw IndexOutOfBoundsException("$index of ${buffer.length}")
        // The next line, as a pass in order reaches it, else found by search.
        if (revision == buffer.revision && index == end + 1 && line + 1 < buffer.lineCount) {
            line++
            start = end + 1
        } else {
            line = buffer.placeOf(index).line
            start = buffer.offsetOf(Place(line, 0))
        }
        revision = buffer.revision
        current = buffer.line(line)
        end = start + current.length
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (startIndex < 0 || endIndex > length || startIndex > endIndex) throw IndexOutOfBoundsException("$startIndex..$endIndex of $length")
        return buffer.text(buffer.placeOf(startIndex), buffer.placeOf(endIndex))
    }

    override fun toString(): String = buffer.text
}
