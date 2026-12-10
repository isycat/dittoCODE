package ditto.ide.code

/**
 * The find bar's matches in an editor: [starts] and [ends] as offsets of its text at [revision], and the [current]
 * one (-1 for none), which the bar selects.
 */
class FoundMatches(val starts: IntArray, val ends: IntArray, val current: Int, val revision: Long) {
    /** The matches as marks by line, in the search-result key: a match over several lines marks each. */
    fun byLine(buffer: TextBuffer): Map<Int, IntArray> {
        val out = HashMap<Int, LineTokens>()
        val key = SEARCH_RESULT.id
        for (i in starts.indices) {
            if (ends[i] == starts[i]) continue
            val start = buffer.placeOf(starts[i])
            val end = buffer.placeOf(ends[i])
            for (line in start.line..end.line) {
                val from = if (line == start.line) start.column else 0
                val to = if (line == end.line) end.column else buffer.lineLength(line)
                if (to > from) out.getOrPut(line) { LineTokens() }.add(from, to, key)
            }
        }
        return out.mapValues { it.value.toArray() }
    }

    /** The matches on lines [first] to [last] of [buffer], each as its start and end place, with whether it is the current one. */
    fun on(buffer: TextBuffer, first: Int, last: Int): List<Triple<Place, Place, Boolean>> {
        val from = buffer.offsetOf(Place(first, 0))
        val to = buffer.offsetOf(Place(last, buffer.lineLength(last)))
        var low = 0
        var high = ends.size
        // The first match ending at or after the first line's start.
        while (low < high) {
            val mid = (low + high) ushr 1
            if (ends[mid] < from) low = mid + 1 else high = mid
        }
        val out = ArrayList<Triple<Place, Place, Boolean>>()
        var i = low
        while (i < starts.size && starts[i] <= to) {
            out += Triple(buffer.placeOf(starts[i]), buffer.placeOf(ends[i]), i == current)
            i++
        }
        return out
    }

    companion object {
        /** IntelliJ's key for text the find bar found. */
        val SEARCH_RESULT = HighlightKey.of("TEXT_SEARCH_RESULT_ATTRIBUTES")
    }
}
