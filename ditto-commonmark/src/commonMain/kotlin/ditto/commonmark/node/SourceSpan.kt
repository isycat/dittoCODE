// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.node

/**
 * Where a node stood in the input: its line and column (both from 0), its index in the whole input, and its length,
 * which never crosses a line.
 */
class SourceSpan private constructor(val lineIndex: Int, val columnIndex: Int, val inputIndex: Int, val length: Int) {
    init {
        require(lineIndex >= 0) { "lineIndex $lineIndex must be >= 0" }
        require(columnIndex >= 0) { "columnIndex $columnIndex must be >= 0" }
        require(inputIndex >= 0) { "inputIndex $inputIndex must be >= 0" }
        require(length >= 0) { "length $length must be >= 0" }
    }

    fun subSpan(beginIndex: Int): SourceSpan = subSpan(beginIndex, length)

    fun subSpan(beginIndex: Int, endIndex: Int): SourceSpan {
        if (beginIndex < 0) throw IndexOutOfBoundsException("beginIndex $beginIndex + must be >= 0")
        if (beginIndex > length) throw IndexOutOfBoundsException("beginIndex $beginIndex must be <= length $length")
        if (endIndex < 0) throw IndexOutOfBoundsException("endIndex $endIndex + must be >= 0")
        if (endIndex > length) throw IndexOutOfBoundsException("endIndex $endIndex must be <= length $length")
        if (beginIndex > endIndex) throw IndexOutOfBoundsException("beginIndex $beginIndex must be <= endIndex $endIndex")
        if (beginIndex == 0 && endIndex == length) return this
        return SourceSpan(lineIndex, columnIndex + beginIndex, inputIndex + beginIndex, endIndex - beginIndex)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SourceSpan) return false
        return lineIndex == other.lineIndex && columnIndex == other.columnIndex && inputIndex == other.inputIndex && length == other.length
    }

    override fun hashCode(): Int = ((((31 + lineIndex) * 31 + columnIndex) * 31 + inputIndex) * 31) + length

    override fun toString(): String = "SourceSpan{line=$lineIndex, column=$columnIndex, input=$inputIndex, length=$length}"

    companion object {
        fun of(line: Int, col: Int, input: Int, length: Int): SourceSpan = SourceSpan(line, col, input, length)
    }
}

/** A list of source spans that joins a span to the one before where they are next to each other. */
class SourceSpans {
    private var spans: MutableList<SourceSpan>? = null

    val sourceSpans: List<SourceSpan> get() = spans ?: emptyList()

    fun addAllFrom(nodes: Iterable<Node>) {
        for (node in nodes) addAll(node.sourceSpans)
    }

    fun addAll(other: List<SourceSpan>) {
        if (other.isEmpty()) return
        val list = spans ?: ArrayList<SourceSpan>().also { spans = it }
        if (list.isEmpty()) {
            list.addAll(other)
        } else {
            val lastIndex = list.size - 1
            val a = list[lastIndex]
            val b = other[0]
            if (a.inputIndex + a.length == b.inputIndex) {
                list[lastIndex] = SourceSpan.of(a.lineIndex, a.columnIndex, a.inputIndex, a.length + b.length)
                list.addAll(other.subList(1, other.size))
            } else {
                list.addAll(other)
            }
        }
    }

    companion object {
        fun empty(): SourceSpans = SourceSpans()
    }
}
