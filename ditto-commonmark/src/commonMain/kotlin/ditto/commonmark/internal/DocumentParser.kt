// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal

import ditto.commonmark.internal.util.Parsing
import ditto.commonmark.node.Block
import ditto.commonmark.node.BlockQuote
import ditto.commonmark.node.Document
import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.Heading
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.IndentedCodeBlock
import ditto.commonmark.node.ListBlock
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.SourceSpan
import ditto.commonmark.node.ThematicBreak
import ditto.commonmark.parser.IncludeSourceSpans
import ditto.commonmark.parser.InlineParserFactory
import ditto.commonmark.parser.SourceLine
import ditto.commonmark.parser.SourceLines
import ditto.commonmark.parser.beta.InlineContentParserFactory
import ditto.commonmark.parser.beta.LinkProcessor
import ditto.commonmark.parser.block.BlockParser
import ditto.commonmark.parser.block.BlockParserFactory
import ditto.commonmark.parser.block.MatchedBlockParser
import ditto.commonmark.parser.block.ParserState
import ditto.commonmark.parser.delimiter.DelimiterProcessor
import ditto.commonmark.text.Characters
import kotlin.reflect.KClass

class DocumentParser(
    private val blockParserFactories: List<BlockParserFactory>,
    private val inlineParserFactory: InlineParserFactory,
    private val inlineContentParserFactories: List<InlineContentParserFactory>,
    private val delimiterProcessors: List<DelimiterProcessor>,
    private val linkProcessors: List<LinkProcessor>,
    private val linkMarkers: Set<Char>,
    private val includeSourceSpans: IncludeSourceSpans,
    private val maxOpenBlockParsers: Int,
    private val maxInlineNesting: Int,
) : ParserState {
    private var currentLine: SourceLine? = null

    /** Line index (0-based) */
    private var lineIndex = -1

    /** current index (offset) in input line (0-based) */
    private var currentIndex = 0

    /** current column of input line (tab causes column to go to next 4-space tab stop) (0-based) */
    private var currentColumn = 0

    /** if the current column is within a tab character (partially consumed tab) */
    private var columnIsInTab = false

    private var nextNonSpace = 0
    private var nextNonSpaceColumn = 0
    private var currentIndent = 0
    private var blank = false

    private val documentBlockParser = DocumentBlockParser()
    private val definitions = Definitions()

    private val openBlockParsers = ArrayList<OpenBlockParser>()
    private val allBlockParsers = ArrayList<BlockParser>()

    init {
        activateBlockParser(OpenBlockParser(documentBlockParser, 0))
    }

    /** The main parsing function. Returns a parsed document AST. */
    fun parse(input: String): Document {
        var lineStart = 0
        var lineBreak: Int
        while (Characters.findLineBreak(input, lineStart).also { lineBreak = it } != -1) {
            val line = input.substring(lineStart, lineBreak)
            parseLine(line, lineStart)
            lineStart = if (lineBreak + 1 < input.length && input[lineBreak] == '\r' && input[lineBreak + 1] == '\n') {
                lineBreak + 2
            } else {
                lineBreak + 1
            }
        }
        if (input.isNotEmpty() && (lineStart == 0 || lineStart < input.length)) {
            val line = input.substring(lineStart)
            parseLine(line, lineStart)
        }
        return finalizeAndProcess()
    }

    override val line: SourceLine get() = currentLine!!
    override val index: Int get() = currentIndex
    override val nextNonSpaceIndex: Int get() = nextNonSpace
    override val column: Int get() = currentColumn
    override val indent: Int get() = currentIndent
    override val isBlank: Boolean get() = blank
    override val activeBlockParser: BlockParser get() = openBlockParsers[openBlockParsers.size - 1].blockParser

    /** Analyze a line of text and update the document appropriately. We parse markdown text by calling this on each line of input, then finalizing the document. */
    private fun parseLine(ln: String, inputIndex: Int) {
        setLine(ln, inputIndex)

        // For each containing block, try to parse the associated line start.
        // The document will always match, so we can skip the first block parser and start at 1 matches
        var matches = 1
        for (i in 1 until openBlockParsers.size) {
            val openBlockParser = openBlockParsers[i]
            val blockParser = openBlockParser.blockParser
            findNextNonSpace()

            val result = blockParser.tryContinue(this)
            if (result is BlockContinueImpl) {
                openBlockParser.sourceIndex = index
                if (result.isFinalize) {
                    addSourceSpans()
                    closeBlockParsers(openBlockParsers.size - i)
                    return
                } else {
                    if (result.newIndex != -1) {
                        setNewIndex(result.newIndex)
                    } else if (result.newColumn != -1) {
                        setNewColumn(result.newColumn)
                    }
                    matches++
                }
            } else {
                break
            }
        }

        var unmatchedBlocks = openBlockParsers.size - matches
        var blockParser = openBlockParsers[matches - 1].blockParser
        var startedNewBlock = false

        var lastIndex = currentIndex

        // Unless last matched container is a code block, try new container starts, adding children to the last
        // matched container:
        var tryBlockStarts = blockParser.block is Paragraph || blockParser.isContainer
        while (tryBlockStarts) {
            lastIndex = currentIndex
            findNextNonSpace()

            // this is a little performance optimization:
            if (isBlank || (currentIndent < Parsing.CODE_BLOCK_INDENT && Characters.isLetter(line.content, nextNonSpace))) {
                setNewIndex(nextNonSpace)
                break
            }

            val blockStart = findBlockStart(blockParser)
            if (blockStart == null) {
                setNewIndex(nextNonSpace)
                break
            }

            startedNewBlock = true
            val sourceIndex = index

            // We're starting a new block. If we have any previous blocks that need to be closed, we need to do it now.
            if (unmatchedBlocks > 0) {
                closeBlockParsers(unmatchedBlocks)
                unmatchedBlocks = 0
            }

            if (blockStart.newIndex != -1) {
                setNewIndex(blockStart.newIndex)
            } else if (blockStart.newColumn != -1) {
                setNewColumn(blockStart.newColumn)
            }

            var replacedSourceSpans: List<SourceSpan>? = null
            if (blockStart.replaceParagraphLines >= 1 || blockStart.isReplaceActiveBlockParser) {
                val activeBlockParser = activeBlockParser
                if (activeBlockParser is ParagraphParser) {
                    val lines = if (blockStart.isReplaceActiveBlockParser) Int.MAX_VALUE else blockStart.replaceParagraphLines
                    replacedSourceSpans = replaceParagraphLines(lines, activeBlockParser)
                } else if (blockStart.isReplaceActiveBlockParser) {
                    replacedSourceSpans = prepareActiveBlockParserForReplacement(activeBlockParser)
                }
            }

            for (newBlockParser in blockStart.blockParsers) {
                addChild(OpenBlockParser(newBlockParser, sourceIndex))
                if (replacedSourceSpans != null) newBlockParser.block.sourceSpans = replacedSourceSpans
                blockParser = newBlockParser
                tryBlockStarts = newBlockParser.isContainer
            }
        }

        // What remains at the offset is a text line. Add the text to the appropriate block.

        // First check for a lazy continuation line
        if (!startedNewBlock && !isBlank && activeBlockParser.canHaveLazyContinuationLines) {
            openBlockParsers[openBlockParsers.size - 1].sourceIndex = lastIndex
            // lazy paragraph continuation
            addLine()
        } else {
            // finalize any blocks not matched
            if (unmatchedBlocks > 0) closeBlockParsers(unmatchedBlocks)

            if (!blockParser.isContainer) {
                addLine()
            } else if (!isBlank) {
                // create paragraph container for line
                val paragraphParser = ParagraphParser()
                addChild(OpenBlockParser(paragraphParser, lastIndex))
                addLine()
            } else {
                // This can happen for a list item like this:
                // ```
                // *
                // list item
                // ```
                //
                // The first line does not start a paragraph yet, but we still want to record source positions.
                addSourceSpans()
            }
        }
    }

    private fun setLine(ln: String, inputIndex: Int) {
        lineIndex++
        currentIndex = 0
        currentColumn = 0
        columnIsInTab = false

        val lineContent = prepareLine(ln)
        var sourceSpan: SourceSpan? = null
        if (includeSourceSpans != IncludeSourceSpans.NONE) {
            sourceSpan = SourceSpan.of(lineIndex, 0, inputIndex, lineContent.length)
        }
        currentLine = SourceLine.of(lineContent, sourceSpan)
    }

    private fun findNextNonSpace() {
        var i = currentIndex
        var cols = currentColumn

        blank = true
        val content = line.content
        val length = content.length
        while (i < length) {
            when (content[i]) {
                ' ' -> {
                    i++
                    cols++
                    continue
                }
                '\t' -> {
                    i++
                    cols += (4 - (cols % 4))
                    continue
                }
            }
            blank = false
            break
        }

        nextNonSpace = i
        nextNonSpaceColumn = cols
        currentIndent = nextNonSpaceColumn - currentColumn
    }

    private fun setNewIndex(newIndex: Int) {
        if (newIndex == currentIndex) {
            // Staying where we are, so keep a partially consumed tab (e.g. after ">\t") as it is
            return
        }
        if (newIndex >= nextNonSpace) {
            // We can start from here, no need to calculate tab stops again
            currentIndex = nextNonSpace
            currentColumn = nextNonSpaceColumn
        }
        val length = line.content.length
        while (currentIndex < newIndex && currentIndex != length) advance()
        // If we're going to an index as opposed to a column, we're never within a tab
        columnIsInTab = false
    }

    private fun setNewColumn(newColumn: Int) {
        if (newColumn >= nextNonSpaceColumn) {
            // We can start from here, no need to calculate tab stops again
            currentIndex = nextNonSpace
            currentColumn = nextNonSpaceColumn
        }
        val length = line.content.length
        while (currentColumn < newColumn && currentIndex != length) advance()
        if (currentColumn > newColumn) {
            // Last character was a tab and we overshot our target
            currentIndex--
            currentColumn = newColumn
            columnIsInTab = true
        } else {
            columnIsInTab = false
        }
    }

    private fun advance() {
        val c = line.content[currentIndex]
        currentIndex++
        if (c == '\t') {
            currentColumn += Parsing.columnsToNextTabStop(currentColumn)
        } else {
            currentColumn++
        }
    }

    /** Add line content to the active block parser. We assume it can accept lines -- that check should be done before calling this. */
    private fun addLine() {
        val lineContent = line.content
        val content: CharSequence = if (columnIsInTab) {
            // Our column is in a partially consumed tab. Expand the remaining columns (to the next tab stop) to spaces.
            val afterTab = currentIndex + 1
            val rest = lineContent.subSequence(afterTab, lineContent.length)
            val spaces = Parsing.columnsToNextTabStop(currentColumn)
            val sb = StringBuilder(spaces + rest.length)
            repeat(spaces) { sb.append(' ') }
            sb.append(rest)
            sb.toString()
        } else if (currentIndex == 0) {
            lineContent
        } else {
            lineContent.subSequence(currentIndex, lineContent.length)
        }
        var sourceSpan: SourceSpan? = null
        val lineSpan = line.sourceSpan
        if (includeSourceSpans == IncludeSourceSpans.BLOCKS_AND_INLINES && currentIndex < lineSpan!!.length) {
            // Note that if we're in a partially-consumed tab the length of the source span and the content don't match.
            sourceSpan = lineSpan.subSpan(currentIndex)
        }
        activeBlockParser.addLine(SourceLine.of(content, sourceSpan))
        addSourceSpans()
    }

    private fun addSourceSpans() {
        if (includeSourceSpans != IncludeSourceSpans.NONE) {
            // Don't add source spans for Document itself (it would get the whole source text), so start at 1, not 0
            for (i in 1 until openBlockParsers.size) {
                val openBlockParser = openBlockParsers[i]
                // In case of a lazy continuation line, the index is less than where the block parser would expect the
                // contents to start, so let's use whichever is smaller.
                val blockIndex = minOf(openBlockParser.sourceIndex, currentIndex)
                val length = line.content.length - blockIndex
                if (length != 0) openBlockParser.blockParser.addSourceSpan(line.sourceSpan!!.subSpan(blockIndex))
            }
        }
    }

    private fun findBlockStart(blockParser: BlockParser): BlockStartImpl? {
        if (openBlockParsers.size > maxOpenBlockParsers) return null
        val matchedBlockParser = MatchedBlockParserImpl(blockParser)
        for (blockParserFactory in blockParserFactories) {
            val result = blockParserFactory.tryStart(this, matchedBlockParser)
            if (result is BlockStartImpl) return result
        }
        return null
    }

    /** Walk through a block & children recursively, parsing string content into inline content where appropriate. */
    private fun processInlines() {
        val context = InlineParserContextImpl(
            inlineContentParserFactories,
            delimiterProcessors,
            linkProcessors,
            linkMarkers,
            maxInlineNesting,
            definitions,
        )
        val inlineParser = inlineParserFactory.create(context)
        for (blockParser in allBlockParsers) blockParser.parseInlines(inlineParser)
    }

    /** Add block of type tag as a child of the tip. If the tip can't accept children, close and finalize it and try its parent, and so on until we find a block that can accept children. */
    private fun addChild(openBlockParser: OpenBlockParser) {
        while (!activeBlockParser.canContain(openBlockParser.blockParser.block)) closeBlockParsers(1)
        activeBlockParser.block.appendChild(openBlockParser.blockParser.block)
        activateBlockParser(openBlockParser)
    }

    private fun activateBlockParser(openBlockParser: OpenBlockParser) {
        openBlockParsers.add(openBlockParser)
    }

    private fun deactivateBlockParser(): OpenBlockParser = openBlockParsers.removeAt(openBlockParsers.size - 1)

    private fun replaceParagraphLines(lines: Int, paragraphParser: ParagraphParser): List<SourceSpan> {
        // Remove lines from paragraph as the new block is using them.
        // If all lines are used, this also unlinks the Paragraph block.
        val sourceSpans = paragraphParser.removeLines(lines)
        // Close the paragraph block parser, which will finalize it.
        closeBlockParsers(1)
        return sourceSpans
    }

    private fun prepareActiveBlockParserForReplacement(blockParser: BlockParser): List<SourceSpan> {
        // Note that we don't want to parse inlines here, as it's getting replaced.
        deactivateBlockParser()

        // Do this so that source positions are calculated, which we will carry over to the replacing block.
        blockParser.closeBlock()
        blockParser.block.unlink()
        return blockParser.block.sourceSpans
    }

    private fun finalizeAndProcess(): Document {
        closeBlockParsers(openBlockParsers.size)
        processInlines()
        return documentBlockParser.block
    }

    private fun closeBlockParsers(count: Int) {
        repeat(count) {
            val blockParser = deactivateBlockParser().blockParser
            finalize(blockParser)
            // Remember for inline parsing. Note that a lot of blocks don't need inline parsing. We could have a separate
            // interface (e.g. BlockParserWithInlines) so that we only have to remember those that actually have inlines
            // to parse.
            allBlockParsers.add(blockParser)
        }
    }

    /** Finalize a block. Close it and do any necessary postprocessing, e.g. setting the content of blocks and collecting link reference definitions from paragraphs. */
    private fun finalize(blockParser: BlockParser) {
        addDefinitionsFrom(blockParser)
        blockParser.closeBlock()
    }

    private fun addDefinitionsFrom(blockParser: BlockParser) {
        for (definitionMap in blockParser.definitions) definitions.addDefinitions(definitionMap)
    }

    private class MatchedBlockParserImpl(override val matchedBlockParser: BlockParser) : MatchedBlockParser {
        override val paragraphLines: SourceLines
            get() = if (matchedBlockParser is ParagraphParser) matchedBlockParser.paragraphLines else SourceLines.empty()
    }

    private class OpenBlockParser(val blockParser: BlockParser, var sourceIndex: Int)

    companion object {
        private val CORE_FACTORY_TYPES: Set<KClass<out Block>> = linkedSetOf(
            BlockQuote::class,
            Heading::class,
            FencedCodeBlock::class,
            HtmlBlock::class,
            ThematicBreak::class,
            ListBlock::class,
            IndentedCodeBlock::class,
        )

        private val NODES_TO_CORE_FACTORIES: Map<KClass<out Block>, BlockParserFactory> = mapOf(
            BlockQuote::class to BlockQuoteParser.Factory(),
            Heading::class to HeadingParser.Factory(),
            FencedCodeBlock::class to FencedCodeBlockParser.Factory(),
            HtmlBlock::class to HtmlBlockParser.Factory(),
            ThematicBreak::class to ThematicBreakParser.Factory(),
            ListBlock::class to ListBlockParser.Factory(),
            IndentedCodeBlock::class to IndentedCodeBlockParser.Factory(),
        )

        val defaultBlockParserTypes: Set<KClass<out Block>> get() = CORE_FACTORY_TYPES

        fun calculateBlockParserFactories(
            customBlockParserFactories: List<BlockParserFactory>,
            enabledBlockTypes: Set<KClass<out Block>>,
        ): List<BlockParserFactory> {
            // By having the custom factories come first, extensions are able to change behavior of core syntax.
            val list = ArrayList(customBlockParserFactories)
            for (blockType in enabledBlockTypes) list.add(NODES_TO_CORE_FACTORIES.getValue(blockType))
            return list
        }

        fun checkEnabledBlockTypes(enabledBlockTypes: Set<KClass<out Block>>) {
            for (enabledBlockType in enabledBlockTypes) {
                require(NODES_TO_CORE_FACTORIES.containsKey(enabledBlockType)) {
                    "Can't enable block type $enabledBlockType, possible options are: ${NODES_TO_CORE_FACTORIES.keys}"
                }
            }
        }

        /** Prepares the input line replacing `\0` */
        private fun prepareLine(line: String): String = if (line.indexOf('\u0000') == -1) line else line.replace('\u0000', '�')
    }
}
