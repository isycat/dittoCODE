// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal

import ditto.commonmark.internal.util.Escaping
import ditto.commonmark.internal.util.LinkScanner
import ditto.commonmark.internal.util.Parsing
import ditto.commonmark.node.Block
import ditto.commonmark.node.BulletList
import ditto.commonmark.node.DefinitionMap
import ditto.commonmark.node.LinkReferenceDefinition
import ditto.commonmark.node.ListBlock
import ditto.commonmark.node.ListItem
import ditto.commonmark.node.OrderedList
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.SourceSpan
import ditto.commonmark.parser.InlineParser
import ditto.commonmark.parser.SourceLine
import ditto.commonmark.parser.SourceLines
import ditto.commonmark.parser.beta.Scanner
import ditto.commonmark.parser.block.AbstractBlockParser
import ditto.commonmark.parser.block.AbstractBlockParserFactory
import ditto.commonmark.parser.block.BlockContinue
import ditto.commonmark.parser.block.BlockStart
import ditto.commonmark.parser.block.MatchedBlockParser
import ditto.commonmark.parser.block.ParserState

class ListBlockParser(override val block: ListBlock) : AbstractBlockParser() {
    private var hadBlankLine = false
    private var linesAfterBlank = 0

    override val isContainer: Boolean get() = true

    override fun canContain(childBlock: Block): Boolean {
        if (childBlock is ListItem) {
            // Another list item is added to this list block. If the previous line was blank, that means this list
            // block is "loose" (not tight).
            if (hadBlankLine && linesAfterBlank == 1) {
                block.isTight = false
                hadBlankLine = false
            }
            return true
        }
        return false
    }

    override fun tryContinue(parserState: ParserState): BlockContinue? {
        if (parserState.isBlank) {
            hadBlankLine = true
            linesAfterBlank = 0
        } else if (hadBlankLine) {
            linesAfterBlank++
        }
        // List blocks themselves don't have any markers, only list items. So try to stay in the list.
        // If there is a block start other than list item, canContain makes sure that this list is closed.
        return BlockContinue.atIndex(parserState.index)
    }

    class Factory : AbstractBlockParserFactory() {
        override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
            val matched = matchedBlockParser.matchedBlockParser
            if (state.indent >= Parsing.CODE_BLOCK_INDENT) return BlockStart.none()
            val markerIndex = state.nextNonSpaceIndex
            val markerColumn = state.column + state.indent
            val inParagraph = matched.block is Paragraph
            val listData = parseList(state.line.content, markerIndex, markerColumn, inParagraph) ?: return BlockStart.none()

            val newColumn = listData.contentColumn
            val listItemParser = ListItemParser(state.indent, newColumn - state.column)

            // prepend the list block if needed
            return if (matched !is ListBlockParser || !listsMatch(matched.block, listData.listBlock)) {
                val listBlockParser = ListBlockParser(listData.listBlock)
                // We start out with assuming a list is tight. If we find a blank line, we set it to loose later.
                listData.listBlock.isTight = true
                BlockStart.of(listBlockParser, listItemParser).atColumn(newColumn)
            } else {
                BlockStart.of(listItemParser).atColumn(newColumn)
            }
        }
    }

    private class ListData(val listBlock: ListBlock, val contentColumn: Int)

    private class ListMarkerData(val listBlock: ListBlock, val indexAfterMarker: Int)

    private companion object {
        /** Parses a list marker and returns the list block and the column where its content starts, or null. */
        fun parseList(line: CharSequence, markerIndex: Int, markerColumn: Int, inParagraph: Boolean): ListData? {
            val listMarker = parseListMarker(line, markerIndex) ?: return null
            val listBlock = listMarker.listBlock

            val indexAfterMarker = listMarker.indexAfterMarker
            val markerLength = indexAfterMarker - markerIndex
            // marker doesn't include tabs, so counting them as columns directly is ok
            val columnAfterMarker = markerColumn + markerLength
            // the column within the line where the content starts
            var contentColumn = columnAfterMarker

            // See at which column the content starts if there is content
            var hasContent = false
            for (i in indexAfterMarker until line.length) {
                val c = line[i]
                if (c == '\t') {
                    contentColumn += Parsing.columnsToNextTabStop(contentColumn)
                } else if (c == ' ') {
                    contentColumn++
                } else {
                    hasContent = true
                    break
                }
            }

            if (inParagraph) {
                // If the list item is ordered, the start number must be 1 to interrupt a paragraph.
                if (listBlock is OrderedList && listBlock.markerStartNumber != 1) return null
                // Empty list item can not interrupt a paragraph.
                if (!hasContent) return null
            }

            if (!hasContent || (contentColumn - columnAfterMarker) > Parsing.CODE_BLOCK_INDENT) {
                // If this line is blank or has a code block, default to 1 space after marker
                contentColumn = columnAfterMarker + 1
            }

            return ListData(listBlock, contentColumn)
        }

        fun parseListMarker(line: CharSequence, index: Int): ListMarkerData? = when (val c = line[index]) {
            // spec: A bullet list marker is a -, +, or * character.
            '-', '+', '*' ->
                if (isSpaceTabOrEnd(line, index + 1)) {
                    ListMarkerData(BulletList().also { it.marker = c.toString() }, index + 1)
                } else {
                    null
                }
            else -> parseOrderedList(line, index)
        }

        // spec: An ordered list marker is a sequence of 1–9 arabic digits (0-9), followed by either a `.` character or a
        // `)` character.
        fun parseOrderedList(line: CharSequence, index: Int): ListMarkerData? {
            var digits = 0
            for (i in index until line.length) {
                when (val c = line[i]) {
                    in '0'..'9' -> {
                        digits++
                        if (digits > 9) return null
                    }
                    '.', ')' ->
                        return if (digits >= 1 && isSpaceTabOrEnd(line, i + 1)) {
                            val number = line.subSequence(index, i).toString()
                            val orderedList = OrderedList()
                            orderedList.markerStartNumber = number.toInt()
                            orderedList.markerDelimiter = c.toString()
                            ListMarkerData(orderedList, i + 1)
                        } else {
                            null
                        }
                    else -> return null
                }
            }
            return null
        }

        fun isSpaceTabOrEnd(line: CharSequence, index: Int): Boolean =
            if (index < line.length) {
                when (line[index]) {
                    ' ', '\t' -> true
                    else -> false
                }
            } else {
                true
            }

        /** Whether the two list items are of the same type, with the same delimiter and bullet character. */
        fun listsMatch(a: ListBlock, b: ListBlock): Boolean = when {
            a is BulletList && b is BulletList -> a.marker == b.marker
            a is OrderedList && b is OrderedList -> a.markerDelimiter == b.markerDelimiter
            else -> false
        }
    }
}

class ListItemParser(markerIndent: Int, private val contentIndent: Int) : AbstractBlockParser() {
    override val block = ListItem().also {
        it.markerIndent = markerIndent
        it.contentIndent = contentIndent
    }

    private var lineBlank = false
    private var previousLineBlank = false

    override val isContainer: Boolean get() = true

    override fun canContain(childBlock: Block): Boolean {
        if (previousLineBlank) {
            // We're right after a blank line. A list item can only contain other blocks then if it's the first block
            // after the item, so the list is loose.
            val parent = block.parent
            if (parent is ListBlock) parent.isTight = false
        }
        return true
    }

    override fun tryContinue(parserState: ParserState): BlockContinue? {
        previousLineBlank = lineBlank
        lineBlank = parserState.isBlank
        if (lineBlank) {
            return if (block.firstChild == null) {
                // Blank line after empty list item
                BlockContinue.none()
            } else {
                BlockContinue.atIndex(parserState.nextNonSpaceIndex)
            }
        }
        return if (parserState.indent >= contentIndent) {
            BlockContinue.atColumn(parserState.column + contentIndent)
        } else {
            BlockContinue.none()
        }
    }
}

class ParagraphParser : AbstractBlockParser() {
    override val block = Paragraph()
    private val linkReferenceDefinitionParser = LinkReferenceDefinitionParser()

    override val canHaveLazyContinuationLines: Boolean get() = true

    override fun tryContinue(parserState: ParserState): BlockContinue? =
        if (!parserState.isBlank) BlockContinue.atIndex(parserState.index) else BlockContinue.none()

    override fun addLine(line: SourceLine) {
        linkReferenceDefinitionParser.parse(line)
    }

    override fun addSourceSpan(sourceSpan: SourceSpan) {
        // Some source spans might belong to link reference definitions, others to the paragraph.
        // The parser will handle that.
        linkReferenceDefinitionParser.addSourceSpan(sourceSpan)
    }

    override val definitions: List<DefinitionMap<*>>
        get() {
            val map = DefinitionMap(LinkReferenceDefinition::class)
            for (def in linkReferenceDefinitionParser.definitions) map.putIfAbsent(def.label!!, def)
            return listOf(map)
        }

    override fun closeBlock() {
        for (def in linkReferenceDefinitionParser.definitions) block.insertBefore(def)
        if (linkReferenceDefinitionParser.paragraphLines.isEmpty()) {
            block.unlink()
        } else {
            block.sourceSpans = linkReferenceDefinitionParser.paragraphSourceSpans
        }
    }

    override fun parseInlines(inlineParser: InlineParser) {
        val lines = linkReferenceDefinitionParser.paragraphLines
        if (!lines.isEmpty()) inlineParser.parse(lines, block)
    }

    val paragraphLines: SourceLines get() = linkReferenceDefinitionParser.paragraphLines

    fun removeLines(lines: Int): List<SourceSpan> = linkReferenceDefinitionParser.removeLines(lines)
}

/**
 * Parser for link reference definitions at the beginning of a paragraph.
 *
 * See https://spec.commonmark.org/0.31.2/#link-reference-definitions
 */
class LinkReferenceDefinitionParser {
    internal var state = State.START_DEFINITION
        private set

    internal var paragraphLines = SourceLines()
        private set
    private val definitionList = ArrayList<LinkReferenceDefinition>()
    private val sourceSpans = ArrayList<SourceSpan>()

    private var label: StringBuilder? = null
    private var destination: String? = null
    private var titleDelimiter = '\u0000'
    private var title: StringBuilder? = null
    private var referenceValid = false
    private var referenceSourceSpanCount = 0

    fun parse(line: SourceLine) {
        paragraphLines.addLine(line)
        if (state == State.PARAGRAPH) {
            // We're in a paragraph now. Link reference definitions can only appear at the beginning, so once we're in
            // a paragraph, there's no going back.
            return
        }

        val scanner = Scanner.of(SourceLines.of(line))
        while (scanner.hasNext()) {
            val success = when (state) {
                State.START_DEFINITION -> startDefinition(scanner)
                State.LABEL -> label(scanner)
                State.DESTINATION -> destination(scanner)
                State.START_TITLE -> startTitle(scanner)
                State.TITLE -> title(scanner)
                State.PARAGRAPH -> throw IllegalStateException("Unknown parsing state: $state")
            }
            // Parsing failed, which means we fall back to treating text as a paragraph.
            if (!success) {
                state = State.PARAGRAPH
                // If parsing of the title part failed, we still have a valid reference that we can add, and we need to
                // do it before the source span for this line is added.
                finishReference()
                return
            }
        }
    }

    fun addSourceSpan(sourceSpan: SourceSpan) {
        sourceSpans.add(sourceSpan)
        // Clearing paragraphLines commits the current line to a valid definition. Its span arrives after parsing, so
        // record the boundary here.
        if (paragraphLines.isEmpty()) referenceSourceSpanCount = sourceSpans.size
    }

    internal val paragraphSourceSpans: List<SourceSpan> get() = sourceSpans

    internal val definitions: List<LinkReferenceDefinition>
        get() {
            finishReference()
            return definitionList
        }

    internal fun removeLines(lines: Int): List<SourceSpan> {
        val removedSpans = ArrayList(sourceSpans.subList(maxOf(sourceSpans.size - lines, 0), sourceSpans.size)).toList()
        val l = paragraphLines.lines
        paragraphLines = SourceLines.of(l.subList(0, maxOf(l.size - lines, 0)))
        removeLast(lines, sourceSpans)
        return removedSpans
    }

    private fun startDefinition(scanner: Scanner): Boolean {
        // Finish any outstanding references now. We don't do this earlier because we need addSourceSpan to have been
        // called before we do it.
        finishReference()

        scanner.whitespace()
        if (!scanner.next('[')) return false

        state = State.LABEL
        val label = StringBuilder()
        this.label = label
        if (!scanner.hasNext()) label.append('\n')
        return true
    }

    private fun label(scanner: Scanner): Boolean {
        val label = this.label!!
        val start = scanner.position()
        if (!LinkScanner.scanLinkLabelContent(scanner)) return false

        label.append(scanner.getSource(start, scanner.position()).content)

        if (!scanner.hasNext()) {
            // label might continue on next line
            label.append('\n')
            return true
        } else if (scanner.next(']')) {
            // end of label
            if (!scanner.next(':')) return false
            // spec: A link label can have at most 999 characters inside the square brackets.
            if (label.length > 999) return false
            val normalizedLabel = Escaping.normalizeLabelContent(label.toString())
            if (normalizedLabel.isEmpty()) return false
            state = State.DESTINATION
            scanner.whitespace()
            return true
        } else {
            return false
        }
    }

    private fun destination(scanner: Scanner): Boolean {
        scanner.whitespace()
        val start = scanner.position()
        if (!LinkScanner.scanLinkDestination(scanner)) return false

        val rawDestination = scanner.getSource(start, scanner.position()).content
        destination = if (rawDestination.startsWith("<")) rawDestination.substring(1, rawDestination.length - 1) else rawDestination

        val whitespace = scanner.whitespace()
        if (!scanner.hasNext()) {
            // Destination was at end of line, so this is a valid reference for sure (and maybe a title).
            // If not at end of line, wait for title to be valid first.
            referenceValid = true
            paragraphLines = SourceLines()
        } else if (whitespace == 0) {
            // spec: The title must be separated from the link destination by whitespace
            return false
        }

        state = State.START_TITLE
        return true
    }

    private fun startTitle(scanner: Scanner): Boolean {
        scanner.whitespace()
        if (!scanner.hasNext()) {
            state = State.START_DEFINITION
            return true
        }

        titleDelimiter = '\u0000'
        when (val c = scanner.peek()) {
            '"', '\'' -> titleDelimiter = c
            '(' -> titleDelimiter = ')'
        }

        if (titleDelimiter != '\u0000') {
            state = State.TITLE
            val title = StringBuilder()
            this.title = title
            scanner.next()
            if (!scanner.hasNext()) title.append('\n')
        } else {
            // There might be another reference instead, try that for the same character.
            state = State.START_DEFINITION
        }
        return true
    }

    private fun title(scanner: Scanner): Boolean {
        val start = scanner.position()
        if (!LinkScanner.scanLinkTitleContent(scanner, titleDelimiter)) {
            // Invalid title, stop. Title collected so far must not be used.
            title = null
            return false
        }

        val title = this.title!!
        title.append(scanner.getSource(start, scanner.position()).content)

        if (!scanner.hasNext()) {
            // Title ran until the end of line, so continue on next line (until we find the delimiter)
            title.append('\n')
            return true
        }

        // Skip delimiter character
        scanner.next()
        scanner.whitespace()
        if (scanner.hasNext()) {
            // spec: No further non-whitespace characters may occur on the line.
            // Title collected so far must not be used.
            this.title = null
            return false
        }
        referenceValid = true
        paragraphLines = SourceLines()

        // See if there's another definition.
        state = State.START_DEFINITION
        return true
    }

    private fun finishReference() {
        if (!referenceValid) return

        val d = Escaping.unescapeString(destination!!)
        val t = title?.let { if (state != State.TITLE) Escaping.unescapeString(it.toString()) else null }
        val definition = LinkReferenceDefinition(label.toString(), d, t)
        val spans = sourceSpans.subList(0, referenceSourceSpanCount)
        definition.sourceSpans = spans
        spans.clear()
        referenceSourceSpanCount = 0
        definitionList.add(definition)

        label = null
        referenceValid = false
        destination = null
        title = null
    }

    internal enum class State {
        /** Looking for the start of a definition, i.e. `[` */
        START_DEFINITION,
        /** Parsing the label, i.e. `foo` within `[foo]` */
        LABEL,
        /** Parsing the destination, i.e. `/url` in `[foo]: /url` */
        DESTINATION,
        /** Looking for the start of a title, i.e. the first `"` in `[foo]: /url "title"` */
        START_TITLE,
        /** Parsing the content of the title, i.e. `title` in `[foo]: /url "title"` */
        TITLE,
        /** End state, no matter what kind of lines we add, they won't be references */
        PARAGRAPH,
    }

    private companion object {
        fun <T> removeLast(n: Int, list: MutableList<T>) {
            if (n >= list.size) {
                list.clear()
            } else {
                repeat(n) { list.removeAt(list.size - 1) }
            }
        }
    }
}
