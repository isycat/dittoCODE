// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.parser.block

import ditto.commonmark.internal.BlockContinueImpl
import ditto.commonmark.internal.BlockStartImpl
import ditto.commonmark.node.Block
import ditto.commonmark.node.DefinitionMap
import ditto.commonmark.node.SourceSpan
import ditto.commonmark.parser.InlineParser
import ditto.commonmark.parser.SourceLine
import ditto.commonmark.parser.SourceLines

/** Parses one block: whether the next line continues it, its lines, and its inline content once closed. */
interface BlockParser {
    /** Whether it holds other blocks (a block quote, a list item). */
    val isContainer: Boolean
    val canHaveLazyContinuationLines: Boolean
    fun canContain(childBlock: Block): Boolean
    val block: Block
    fun tryContinue(parserState: ParserState): BlockContinue?
    fun addLine(line: SourceLine)
    fun addSourceSpan(sourceSpan: SourceSpan)
    val definitions: List<DefinitionMap<*>>
    fun closeBlock()
    fun parseInlines(inlineParser: InlineParser)
}

abstract class AbstractBlockParser : BlockParser {
    override val isContainer: Boolean get() = false
    override val canHaveLazyContinuationLines: Boolean get() = false
    override fun canContain(childBlock: Block): Boolean = false
    override fun addLine(line: SourceLine) {}
    override fun addSourceSpan(sourceSpan: SourceSpan) = block.addSourceSpan(sourceSpan)
    override val definitions: List<DefinitionMap<*>> get() = emptyList()
    override fun closeBlock() {}
    override fun parseInlines(inlineParser: InlineParser) {}
}

/** Starts a block parser where a line begins a block of its kind. */
fun interface BlockParserFactory {
    fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart?
}

abstract class AbstractBlockParserFactory : BlockParserFactory

/** How a block goes on at a line: where on the line its content goes on, or that it is finished. */
abstract class BlockContinue protected constructor() {
    companion object {
        fun none(): BlockContinue? = null
        fun atIndex(newIndex: Int): BlockContinue = BlockContinueImpl(newIndex, -1, false)
        fun atColumn(newColumn: Int): BlockContinue = BlockContinueImpl(-1, newColumn, false)
        fun finished(): BlockContinue = BlockContinueImpl(-1, -1, true)
    }
}

/** The block parsers a line starts, and where on the line their content begins. */
abstract class BlockStart protected constructor() {
    abstract fun atIndex(newIndex: Int): BlockStart
    abstract fun atColumn(newColumn: Int): BlockStart
    abstract fun replaceParagraphLines(lines: Int): BlockStart
    /** Replaces the active block parser (and its block) with the new one, which takes over its source spans. */
    abstract fun replaceActiveBlockParser(): BlockStart

    companion object {
        fun none(): BlockStart? = null
        fun of(vararg blockParsers: BlockParser): BlockStart = BlockStartImpl(blockParsers)
    }
}

interface MatchedBlockParser {
    val matchedBlockParser: BlockParser
    val paragraphLines: SourceLines
}

/** The parser's state at a line, for block parsers to decide on. */
interface ParserState {
    val line: SourceLine
    val index: Int
    val nextNonSpaceIndex: Int
    val column: Int
    val indent: Int
    val isBlank: Boolean
    val activeBlockParser: BlockParser
}
