// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.parser

import ditto.commonmark.node.SourceSpan

/** A line or part of a line of the input, and where it stood when the parser keeps source spans. */
class SourceLine private constructor(val content: CharSequence, val sourceSpan: SourceSpan?) {
    fun substring(beginIndex: Int, endIndex: Int): SourceLine {
        val newContent = content.subSequence(beginIndex, endIndex)
        var newSourceSpan: SourceSpan? = null
        if (sourceSpan != null) {
            val length = endIndex - beginIndex
            if (length != 0) {
                newSourceSpan = SourceSpan.of(sourceSpan.lineIndex, sourceSpan.columnIndex + beginIndex, sourceSpan.inputIndex + beginIndex, length)
            }
        }
        return of(newContent, newSourceSpan)
    }

    companion object {
        fun of(content: CharSequence, sourceSpan: SourceSpan?): SourceLine = SourceLine(content, sourceSpan)
    }
}

/** Lines of the input, as a block's content. */
class SourceLines {
    private val list = ArrayList<SourceLine>()

    fun addLine(sourceLine: SourceLine) {
        list.add(sourceLine)
    }

    val lines: List<SourceLine> get() = list

    fun isEmpty(): Boolean = list.isEmpty()

    val content: String
        get() {
            val sb = StringBuilder()
            for (i in list.indices) {
                if (i != 0) sb.append('\n')
                sb.append(list[i].content)
            }
            return sb.toString()
        }

    val sourceSpans: List<SourceSpan>
        get() {
            val sourceSpans = ArrayList<SourceSpan>()
            for (line in list) line.sourceSpan?.let(sourceSpans::add)
            return sourceSpans
        }

    companion object {
        fun empty(): SourceLines = SourceLines()
        fun of(sourceLine: SourceLine): SourceLines = SourceLines().also { it.addLine(sourceLine) }
        fun of(sourceLines: List<SourceLine>): SourceLines = SourceLines().also { it.list.addAll(sourceLines) }
    }
}

/** Whether the parser keeps where each node stood in the input, and how finely. */
enum class IncludeSourceSpans {
    NONE,
    BLOCKS,
    BLOCKS_AND_INLINES,
}
