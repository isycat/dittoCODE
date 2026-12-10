// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal

import ditto.commonmark.internal.util.Parsing
import ditto.commonmark.node.Block
import ditto.commonmark.node.BlockQuote
import ditto.commonmark.node.IndentedCodeBlock
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.ThematicBreak
import ditto.commonmark.parser.SourceLine
import ditto.commonmark.parser.block.AbstractBlockParser
import ditto.commonmark.parser.block.AbstractBlockParserFactory
import ditto.commonmark.parser.block.BlockContinue
import ditto.commonmark.parser.block.BlockStart
import ditto.commonmark.parser.block.MatchedBlockParser
import ditto.commonmark.parser.block.ParserState
import ditto.commonmark.text.Characters

class BlockQuoteParser : AbstractBlockParser() {
    override val block = BlockQuote()
    override val isContainer: Boolean get() = true
    override fun canContain(childBlock: Block): Boolean = true

    override fun tryContinue(parserState: ParserState): BlockContinue? {
        val nextNonSpace = parserState.nextNonSpaceIndex
        if (isMarker(parserState, nextNonSpace)) {
            var newColumn = parserState.column + parserState.indent + 1
            if (Characters.isSpaceOrTab(parserState.line.content, nextNonSpace + 1)) newColumn++
            return BlockContinue.atColumn(newColumn)
        }
        return BlockContinue.none()
    }

    class Factory : AbstractBlockParserFactory() {
        override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
            val nextNonSpace = state.nextNonSpaceIndex
            if (isMarker(state, nextNonSpace)) {
                var newColumn = state.column + state.indent + 1
                if (Characters.isSpaceOrTab(state.line.content, nextNonSpace + 1)) newColumn++
                return BlockStart.of(BlockQuoteParser()).atColumn(newColumn)
            }
            return BlockStart.none()
        }
    }

    private companion object {
        fun isMarker(state: ParserState, index: Int): Boolean {
            val line = state.line.content
            return state.indent < Parsing.CODE_BLOCK_INDENT && index < line.length && line[index] == '>'
        }
    }
}

class ThematicBreakParser(literal: String) : AbstractBlockParser() {
    override val block = ThematicBreak().also { it.literal = literal }

    override fun tryContinue(parserState: ParserState): BlockContinue? = BlockContinue.none()

    class Factory : AbstractBlockParserFactory() {
        override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
            if (state.indent >= 4) return BlockStart.none()
            val nextNonSpace = state.nextNonSpaceIndex
            val line = state.line.content
            if (isThematicBreak(line, nextNonSpace)) {
                val literal = line.subSequence(state.index, line.length).toString()
                return BlockStart.of(ThematicBreakParser(literal)).atIndex(line.length)
            }
            return BlockStart.none()
        }
    }

    private companion object {
        fun isThematicBreak(line: CharSequence, index: Int): Boolean {
            var dashes = 0
            var underscores = 0
            var asterisks = 0
            for (i in index until line.length) {
                when (line[i]) {
                    '-' -> dashes++
                    '_' -> underscores++
                    '*' -> asterisks++
                    ' ', '\t' -> {}
                    else -> return false
                }
            }
            return (dashes >= 3 && underscores == 0 && asterisks == 0) ||
                (underscores >= 3 && dashes == 0 && asterisks == 0) ||
                (asterisks >= 3 && dashes == 0 && underscores == 0)
        }
    }
}

class IndentedCodeBlockParser : AbstractBlockParser() {
    override val block = IndentedCodeBlock()
    private val lines = ArrayList<CharSequence>()

    override fun tryContinue(parserState: ParserState): BlockContinue? = when {
        parserState.indent >= Parsing.CODE_BLOCK_INDENT -> BlockContinue.atColumn(parserState.column + Parsing.CODE_BLOCK_INDENT)
        parserState.isBlank -> BlockContinue.atIndex(parserState.nextNonSpaceIndex)
        else -> BlockContinue.none()
    }

    override fun addLine(line: SourceLine) {
        lines.add(line.content)
    }

    override fun closeBlock() {
        var lastNonBlank = lines.size - 1
        while (lastNonBlank >= 0) {
            if (!Characters.isBlank(lines[lastNonBlank])) break
            lastNonBlank--
        }
        val sb = StringBuilder()
        for (i in 0 until lastNonBlank + 1) {
            sb.append(lines[i])
            sb.append('\n')
        }
        block.literal = sb.toString()
    }

    class Factory : AbstractBlockParserFactory() {
        override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
            if (state.indent >= Parsing.CODE_BLOCK_INDENT && !state.isBlank && state.activeBlockParser.block !is Paragraph) {
                return BlockStart.of(IndentedCodeBlockParser()).atColumn(state.column + Parsing.CODE_BLOCK_INDENT)
            }
            return BlockStart.none()
        }
    }
}
