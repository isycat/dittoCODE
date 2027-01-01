package ditto.ide.code

/** Where a lexer writes the coloured spans of one line, in order: each from [start] to just before [end], of [key]. */
class LineTokens {
    var data = IntArray(48)
        private set
    var size = 0
        private set

    fun add(start: Int, end: Int, key: HighlightKey) = add(start, end, key.id)

    /** A span of [code]: a key's id, or what a [StyledLexer] styles spans by. */
    fun add(start: Int, end: Int, code: Int) {
        if (end <= start) return
        if (size > 0 && data[size - 1] == code && data[size - 2] == start) {
            data[size - 2] = end
            return
        }
        if (size + 3 > data.size) data = data.copyOf(data.size * 2)
        data[size] = start
        data[size + 1] = end
        data[size + 2] = code
        size += 3
    }

    fun clear() {
        size = 0
    }

    /** What was written, as `[start, end, key]` triples, kept. */
    fun toArray(): IntArray = data.copyOf(size)
}
