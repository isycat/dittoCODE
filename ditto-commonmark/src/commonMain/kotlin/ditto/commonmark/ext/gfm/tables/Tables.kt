// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.ext.gfm.tables

import ditto.commonmark.Extension
import ditto.commonmark.node.CustomBlock
import ditto.commonmark.node.CustomNode
import ditto.commonmark.node.Node
import ditto.commonmark.node.SourceSpan
import ditto.commonmark.parser.InlineParser
import ditto.commonmark.parser.Parser
import ditto.commonmark.parser.SourceLine
import ditto.commonmark.parser.SourceLines
import ditto.commonmark.parser.block.AbstractBlockParser
import ditto.commonmark.parser.block.AbstractBlockParserFactory
import ditto.commonmark.parser.block.BlockContinue
import ditto.commonmark.parser.block.BlockStart
import ditto.commonmark.parser.block.MatchedBlockParser
import ditto.commonmark.parser.block.ParserState
import ditto.commonmark.text.Characters

/** Table block containing a [TableHead] and optionally a [TableBody]. */
class TableBlock : CustomBlock()

/** Head part of a [TableBlock] containing [TableRow]s. */
class TableHead : CustomNode()

/** Body part of a [TableBlock] containing [TableRow]s. */
class TableBody : CustomNode()

/** Table row of a [TableHead] or [TableBody] containing [TableCell]s. */
class TableRow : CustomNode()

/** Table cell of a [TableRow] containing inline nodes. */
class TableCell : CustomNode() {
    /** Whether the cell is a header or not. */
    var isHeader: Boolean = false

    /** The cell alignment, or null if no specific alignment. */
    var alignment: Alignment? = null

    /** The cell width (the number of dash and colon characters in the delimiter row of the table for this column). */
    var width: Int = 0

    /** How the cell is aligned horizontally. */
    enum class Alignment { LEFT, CENTER, RIGHT }
}

/**
 * Extension for GFM tables using "|" pipes (GitHub Flavored Markdown).
 *
 * Create it with [create] or [builder] and then configure it on the builders ([Parser.Builder.extensions]). The parsed
 * tables are turned into [TableBlock] blocks.
 *
 * See [Tables (extension) in GitHub Flavored Markdown Spec](https://github.github.com/gfm/#tables-extension-)
 */
class TablesExtension private constructor(builder: Builder) : Parser.ParserExtension {
    private val maxCells: Int? = builder.maxCells

    override fun extend(parserBuilder: Parser.Builder) {
        parserBuilder.customBlockParserFactory(TableBlockParser.Factory(maxCells))
    }

    class Builder {
        internal var maxCells: Int? = DEFAULT_MAX_CELLS

        /**
         * Limit how many table cells a document may have before parsing is aborted (with an exception). Protects
         * against excessive output for input with many columns (as each row is padded to have the same number of
         * cells as the header). Null for no limit; default [DEFAULT_MAX_CELLS].
         */
        fun maxCells(maxCells: Int?): Builder {
            this.maxCells = maxCells
            return this
        }

        fun build(): Extension = TablesExtension(this)
    }

    companion object {
        /** The default for [Builder.maxCells]. */
        const val DEFAULT_MAX_CELLS = 1_000_000

        fun create(): Extension = builder().build()

        fun builder(): Builder = Builder()
    }
}

internal class TableBlockParser private constructor(
    private val columns: List<TableCellInfo>,
    headerLine: SourceLine,
    private val maxCells: Int?,
) : AbstractBlockParser() {
    override val block = TableBlock()
    private val rowLines = ArrayList<SourceLine>().also { it.add(headerLine) }
    private var cells = 0
    private var lazyContinuation = true

    override val canHaveLazyContinuationLines: Boolean get() = lazyContinuation

    override fun tryContinue(parserState: ParserState): BlockContinue? {
        val content = parserState.line.content
        val pipe = Characters.find('|', content, parserState.nextNonSpaceIndex)
        if (pipe != -1) {
            if (pipe == parserState.nextNonSpaceIndex) {
                // If we *only* have a pipe character (and whitespace), that is not a valid table row and ends the table.
                if (Characters.skipSpaceTab(content, pipe + 1, content.length) == content.length) {
                    // We also don't want the pipe to be added via lazy continuation.
                    lazyContinuation = false
                    return BlockContinue.none()
                }
            }
            return BlockContinue.atIndex(parserState.index)
        }
        return BlockContinue.none()
    }

    override fun addLine(line: SourceLine) {
        rowLines.add(line)
    }

    override fun parseInlines(inlineParser: InlineParser) {
        val sourceSpans = block.sourceSpans
        val headerSourceSpan = if (sourceSpans.isNotEmpty()) sourceSpans[0] else null

        val head: Node = TableHead()
        if (headerSourceSpan != null) head.addSourceSpan(headerSourceSpan)
        block.appendChild(head)

        val headerRow = TableRow()
        headerRow.sourceSpans = head.sourceSpans
        head.appendChild(headerRow)

        val headerCells = split(rowLines[0])
        val headerColumns = headerCells.size
        for (i in 0 until headerColumns) {
            val tableCell = parseCell(headerCells[i], i, inlineParser)
            tableCell.isHeader = true
            headerRow.appendChild(tableCell)
        }

        var body: TableBody? = null
        // Body starts at index 2. 0 is header, 1 is separator.
        for (rowIndex in 2 until rowLines.size) {
            val rowLine = rowLines[rowIndex]
            val sourceSpan = if (rowIndex < sourceSpans.size) sourceSpans[rowIndex] else null
            val cells = split(rowLine)
            val row = TableRow()
            if (sourceSpan != null) row.addSourceSpan(sourceSpan)

            // Body can not have more columns than head
            for (i in 0 until headerColumns) {
                val cell = if (i < cells.size) cells[i] else SourceLine.of("", null)
                row.appendChild(parseCell(cell, i, inlineParser))
            }

            if (body == null) {
                // It's valid to have a table without body. In that case, don't add an empty TableBody node.
                body = TableBody()
                block.appendChild(body)
            }
            body.appendChild(row)
            // commonmark-java adds the span even where there is none (parsed without spans), leaving nulls in the
            // list; a span list here never holds null.
            if (sourceSpan != null) body.addSourceSpan(sourceSpan)
        }
    }

    private fun parseCell(cell: SourceLine, column: Int, inlineParser: InlineParser): TableCell {
        if (maxCells != null) {
            require(cells < maxCells) { "Aborting parsing because maximum number of cells reached (maxCells = $maxCells)" }
            cells++
        }

        val tableCell = TableCell()
        val sourceSpan: SourceSpan? = cell.sourceSpan
        if (sourceSpan != null) tableCell.addSourceSpan(sourceSpan)

        if (column < columns.size) {
            val cellInfo = columns[column]
            tableCell.alignment = cellInfo.alignment
            tableCell.width = cellInfo.width
        }

        val content = cell.content
        val start = Characters.skipSpaceTab(content, 0, content.length)
        val end = Characters.skipSpaceTabBackwards(content, content.length - 1, start)
        inlineParser.parse(SourceLines.of(cell.substring(start, end + 1)), tableCell)

        return tableCell
    }

    class Factory(private val maxCells: Int?) : AbstractBlockParserFactory() {
        override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
            val paragraphLines = matchedBlockParser.paragraphLines.lines
            if (paragraphLines.isEmpty()) return BlockStart.none()
            val previousLine = paragraphLines[paragraphLines.size - 1].content
            if (Characters.find('|', previousLine, 0) != -1) {
                val line = state.line
                val separatorLine = line.substring(state.index, line.content.length)
                val columns = parseSeparator(separatorLine.content)
                if (!columns.isNullOrEmpty()) {
                    val paragraph = paragraphLines[paragraphLines.size - 1]
                    val headerCells = split(paragraph)
                    if (columns.size >= headerCells.size) {
                        val parser = TableBlockParser(columns, paragraph, maxCells)
                        return BlockStart.of(parser).atIndex(state.index).replaceParagraphLines(1)
                    }
                }
            }
            return BlockStart.none()
        }
    }

    internal class TableCellInfo(val alignment: TableCell.Alignment?, val width: Int)

    private companion object {
        fun split(line: SourceLine): List<SourceLine> {
            val row = line.content
            val nonSpace = Characters.skipSpaceTab(row, 0, row.length)
            var cellStart = nonSpace
            var cellEnd = row.length
            if (row[nonSpace] == '|') {
                // This row has leading/trailing pipes - skip the leading pipe
                cellStart = nonSpace + 1
                // Strip whitespace from the end but not the pipe or we could miss an empty ("||") cell
                val nonSpaceEnd = Characters.skipSpaceTabBackwards(row, row.length - 1, cellStart)
                cellEnd = nonSpaceEnd + 1
            }
            val cells = ArrayList<SourceLine>()
            val sb = StringBuilder()
            var i = cellStart
            while (i < cellEnd) {
                when (val c = row[i]) {
                    '\\' ->
                        if (i + 1 < cellEnd && row[i + 1] == '|') {
                            // Pipe is special for table parsing. An escaped pipe doesn't result in a new cell, but is
                            // passed down to inline parsing as an unescaped pipe. Note that that applies even for the
                            // `\|` in an input like `\\|` - in other words, table parsing doesn't support escaping
                            // backslashes.
                            sb.append('|')
                            i++
                        } else {
                            // Preserve backslash before other characters or at end of line.
                            sb.append('\\')
                        }
                    '|' -> {
                        cells.add(SourceLine.of(sb.toString(), line.substring(cellStart, i).sourceSpan))
                        sb.setLength(0)
                        // + 1 to skip the pipe itself for the next cell's span
                        cellStart = i + 1
                    }
                    else -> sb.append(c)
                }
                i++
            }
            if (sb.isNotEmpty()) cells.add(SourceLine.of(sb.toString(), line.substring(cellStart, line.content.length).sourceSpan))
            return cells
        }

        // Examples of valid separators:
        //
        // |-
        // -|
        // |-|
        // -|-
        // |-|-|
        // --- | ---
        fun parseSeparator(s: CharSequence): List<TableCellInfo>? {
            val columns = ArrayList<TableCellInfo>()
            var pipes = 0
            var valid = false
            var i = 0
            var width = 0
            while (i < s.length) {
                when (val c = s[i]) {
                    '|' -> {
                        i++
                        pipes++
                        // More than one adjacent pipe not allowed
                        if (pipes > 1) return null
                        // Need at lest one pipe, even for a one column table
                        valid = true
                    }
                    '-', ':' -> {
                        // Need a pipe after the first column (first column doesn't need to start with one)
                        if (pipes == 0 && columns.isNotEmpty()) return null
                        var left = false
                        var right = false
                        if (c == ':') {
                            left = true
                            i++
                            width++
                        }
                        var haveDash = false
                        while (i < s.length && s[i] == '-') {
                            i++
                            width++
                            haveDash = true
                        }
                        // Need at least one dash
                        if (!haveDash) return null
                        if (i < s.length && s[i] == ':') {
                            right = true
                            i++
                            width++
                        }
                        columns.add(TableCellInfo(alignment(left, right), width))
                        width = 0
                        // Next, need another pipe
                        pipes = 0
                    }
                    // White space is allowed between pipes and columns
                    ' ', '\t' -> i++
                    // Any other character is invalid
                    else -> return null
                }
            }
            if (!valid) return null
            return columns
        }

        fun alignment(left: Boolean, right: Boolean): TableCell.Alignment? = when {
            left && right -> TableCell.Alignment.CENTER
            left -> TableCell.Alignment.LEFT
            right -> TableCell.Alignment.RIGHT
            else -> null
        }
    }
}
