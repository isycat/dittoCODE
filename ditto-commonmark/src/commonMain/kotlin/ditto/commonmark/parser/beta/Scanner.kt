// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.parser.beta

import ditto.commonmark.node.SourceSpan
import ditto.commonmark.parser.SourceLine
import ditto.commonmark.parser.SourceLines
import ditto.commonmark.text.CharMatcher

/** A place in a [Scanner]'s lines. */
class Position internal constructor(internal val lineIndex: Int, internal val index: Int) : Comparable<Position> {
    override fun equals(other: Any?): Boolean = this === other || (other is Position && lineIndex == other.lineIndex && index == other.index)
    override fun hashCode(): Int = (31 + lineIndex) * 31 + index
    override fun compareTo(other: Position): Int {
        val lineCmp = lineIndex.compareTo(other.lineIndex)
        if (lineCmp != 0) return lineCmp
        return index.compareTo(other.index)
    }
}

/** Reads lines character by character: what is next, matching, finding and going back to a position. */
class Scanner internal constructor(private val lines: List<SourceLine>, private var lineIndex: Int, private var index: Int) {
    private var line: SourceLine = SourceLine.of("", null)
    private var lineLength = 0

    init {
        if (lines.isNotEmpty()) {
            checkPosition(lineIndex, index)
            setLine(lines[lineIndex])
        }
    }

    fun peek(): Char {
        if (index < lineLength) return line.content[index]
        return if (lineIndex < lines.size - 1) '\n' else END
    }

    fun peekCodePoint(): Int {
        if (index < lineLength) {
            val c = line.content[index]
            if (c.isHighSurrogate() && index + 1 < lineLength) {
                val low = line.content[index + 1]
                if (low.isLowSurrogate()) return toCodePoint(c, low)
            }
            return c.code
        }
        return if (lineIndex < lines.size - 1) '\n'.code else END.code
    }

    fun peekPreviousCodePoint(): Int {
        if (index > 0) {
            val prev = index - 1
            val c = line.content[prev]
            if (c.isLowSurrogate() && prev > 0) {
                val high = line.content[prev - 1]
                if (high.isHighSurrogate()) return toCodePoint(high, c)
            }
            return c.code
        }
        return if (lineIndex > 0) '\n'.code else END.code
    }

    fun hasNext(): Boolean = if (index < lineLength) true else lineIndex < lines.size - 1

    fun next() {
        index++
        if (index > lineLength) {
            lineIndex++
            if (lineIndex < lines.size) setLine(lines[lineIndex]) else setLine(SourceLine.of("", null))
            index = 0
        }
    }

    /** Past the ASCII letters and digits next on this line, as [next] on each goes: a picture in an address is millions of them. */
    internal fun nextWordCharacters() {
        val content = line.content
        var at = index
        while (at < lineLength) {
            val c = content[at]
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9') at++ else break
        }
        index = at
    }

    private fun prev() {
        if (index > 0) {
            index--
        } else if (lineIndex > 0) {
            lineIndex--
            if (lineIndex < lines.size) setLine(lines[lineIndex]) else setLine(SourceLine.of("", null))
            index = lineLength
        }
    }

    fun next(c: Char): Boolean {
        if (peek() == c) {
            next()
            return true
        }
        return false
    }

    fun next(content: String): Boolean {
        if (index < lineLength && index + content.length <= lineLength) {
            for (i in content.indices) if (line.content[index + i] != content[i]) return false
            index += content.length
            return true
        }
        return false
    }

    fun matchMultiple(c: Char): Int {
        var count = 0
        while (peek() == c) {
            count++
            next()
        }
        return count
    }

    fun match(matcher: CharMatcher): Int {
        var count = 0
        while (matcher.matches(peek())) {
            count++
            next()
        }
        return count
    }

    fun whitespace(): Int {
        var count = 0
        while (true) {
            when (peek()) {
                ' ', '\t', '\n', '\u000B', '\u000C', '\r' -> {
                    count++
                    next()
                }
                else -> return count
            }
        }
    }

    fun find(c: Char): Int {
        var count = 0
        while (true) {
            val cur = peek()
            if (cur == END) return -1 else if (cur == c) return count
            count++
            next()
        }
    }

    fun find(matcher: CharMatcher): Int {
        var count = 0
        while (true) {
            val c = peek()
            if (c == END) return -1 else if (matcher.matches(c)) return count
            count++
            next()
        }
    }

    fun findPrev(c: Char, bound: Position): Int {
        checkLowerBound(bound)
        return findPrev(c, null, bound.lineIndex, bound.index)
    }

    fun findPrev(matcher: CharMatcher, bound: Position): Int {
        checkLowerBound(bound)
        return findPrev(END, matcher, bound.lineIndex, bound.index)
    }

    private fun findPrev(c: Char, matcher: CharMatcher?, boundLine: Int, boundIndex: Int): Int {
        var count = 0
        while (true) {
            val cur = peek()
            if (cur != END && (if (matcher != null) matcher.matches(cur) else cur == c)) return count
            if (lineIndex == boundLine && index == boundIndex) return -1
            val lineBefore = lineIndex
            val indexBefore = index
            prev()
            if (lineIndex == lineBefore && index == indexBefore) return -1
            count++
        }
    }

    fun position(): Position = Position(lineIndex, index)

    fun setPosition(position: Position) {
        checkPosition(position.lineIndex, position.index)
        lineIndex = position.lineIndex
        index = position.index
        setLine(lines[lineIndex])
    }

    fun getSource(begin: Position, end: Position): SourceLines {
        if (begin.lineIndex == end.lineIndex) {
            val line = lines[begin.lineIndex]
            val newContent = line.content.subSequence(begin.index, end.index)
            val newSourceSpan: SourceSpan? = line.sourceSpan?.subSpan(begin.index, end.index)
            return SourceLines.of(SourceLine.of(newContent, newSourceSpan))
        }
        val sourceLines = SourceLines.empty()
        val firstLine = lines[begin.lineIndex]
        sourceLines.addLine(firstLine.substring(begin.index, firstLine.content.length))
        for (l in begin.lineIndex + 1 until end.lineIndex) sourceLines.addLine(lines[l])
        sourceLines.addLine(lines[end.lineIndex].substring(0, end.index))
        return sourceLines
    }

    private fun setLine(line: SourceLine) {
        this.line = line
        lineLength = line.content.length
    }

    private fun checkPosition(lineIndex: Int, index: Int) {
        require(lineIndex >= 0 && lineIndex < lines.size) { "Line index $lineIndex out of range, number of lines: ${lines.size}" }
        val line = lines[lineIndex]
        require(index >= 0 && index <= line.content.length) { "Index $index out of range, line length: ${line.content.length}" }
    }

    private fun checkLowerBound(position: Position) {
        if (lines.isEmpty()) {
            require(position.lineIndex == 0) { "Line index ${position.lineIndex} out of range, number of lines: ${lines.size}" }
            require(position.index == 0) { "Index ${position.index} out of range, line length: 0" }
        } else {
            checkPosition(position.lineIndex, position.index)
        }
        require(!(position.lineIndex > lineIndex || (position.lineIndex == lineIndex && position.index > index))) {
            "Bound line ${position.lineIndex} index ${position.index} is after the current position line $lineIndex index $index"
        }
    }

    private fun toCodePoint(high: Char, low: Char): Int = ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000

    companion object {
        const val END: Char = '\u0000'

        fun of(lines: SourceLines): Scanner = Scanner(lines.lines, 0, 0)
    }
}
