// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal

import ditto.commonmark.internal.util.Escaping
import ditto.commonmark.internal.util.Parsing
import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.Heading
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.Paragraph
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
import ditto.commonmark.text.Characters

class FencedCodeBlockParser(private val fenceChar: Char, fenceLength: Int, fenceIndent: Int) : AbstractBlockParser() {
    override val block = FencedCodeBlock()
    private val openingFenceLength = fenceLength
    private var firstLine: String? = null
    private val otherLines = StringBuilder()

    init {
        block.fenceCharacter = fenceChar.toString()
        block.openingFenceLength = fenceLength
        block.fenceIndent = fenceIndent
    }

    override fun tryContinue(parserState: ParserState): BlockContinue? {
        val nextNonSpace = parserState.nextNonSpaceIndex
        var newIndex = parserState.index
        val line = parserState.line.content
        if (parserState.indent < Parsing.CODE_BLOCK_INDENT && nextNonSpace < line.length && tryClosing(line, nextNonSpace)) {
            return BlockContinue.finished()
        } else {
            var i = block.fenceIndent
            val length = line.length
            while (i > 0 && newIndex < length && line[newIndex] == ' ') {
                newIndex++
                i--
            }
        }
        return BlockContinue.atIndex(newIndex)
    }

    override fun addLine(line: SourceLine) {
        if (firstLine == null) {
            firstLine = line.content.toString()
        } else {
            otherLines.append(line.content)
            otherLines.append('\n')
        }
    }

    override fun closeBlock() {
        block.info = Escaping.unescapeString(Parsing.trim(firstLine!!))
        block.literal = otherLines.toString()
    }

    class Factory : AbstractBlockParserFactory() {
        override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
            val indent = state.indent
            if (indent >= Parsing.CODE_BLOCK_INDENT) return BlockStart.none()
            val nextNonSpace = state.nextNonSpaceIndex
            val blockParser = checkOpener(state.line.content, nextNonSpace, indent) ?: return BlockStart.none()
            return BlockStart.of(blockParser).atIndex(nextNonSpace + blockParser.block.openingFenceLength!!)
        }
    }

    private fun tryClosing(line: CharSequence, index: Int): Boolean {
        val fences = Characters.skip(fenceChar, line, index, line.length) - index
        if (fences < openingFenceLength) return false
        val after = Characters.skipSpaceTab(line, index + fences, line.length)
        if (after == line.length) {
            block.closingFenceLength = fences
            return true
        }
        return false
    }

    private companion object {
        fun checkOpener(line: CharSequence, index: Int, indent: Int): FencedCodeBlockParser? {
            val length = line.length
            val backticks = Characters.skip('`', line, index, length) - index
            val tildes = Characters.skip('~', line, index, length) - index
            return when {
                backticks >= 3 -> if (Characters.find('`', line, index + backticks) != -1) null else FencedCodeBlockParser('`', backticks, indent)
                tildes >= 3 -> FencedCodeBlockParser('~', tildes, indent)
                else -> null
            }
        }
    }
}

class HeadingParser(level: Int, private val content: SourceLines) : AbstractBlockParser() {
    override val block = Heading().also { it.level = level }

    override fun tryContinue(parserState: ParserState): BlockContinue? = BlockContinue.none()

    override fun parseInlines(inlineParser: InlineParser) = inlineParser.parse(content, block)

    class Factory : AbstractBlockParserFactory() {
        override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
            if (state.indent >= Parsing.CODE_BLOCK_INDENT) return BlockStart.none()
            val line = state.line
            val nextNonSpace = state.nextNonSpaceIndex
            if (line.content[nextNonSpace] == '#') {
                val atxHeading = getAtxHeading(line.substring(nextNonSpace, line.content.length))
                if (atxHeading != null) return BlockStart.of(atxHeading).atIndex(line.content.length)
            }
            val setextHeadingLevel = getSetextHeadingLevel(line.content, nextNonSpace)
            if (setextHeadingLevel > 0) {
                val paragraph = matchedBlockParser.paragraphLines
                if (!paragraph.isEmpty()) {
                    return BlockStart.of(HeadingParser(setextHeadingLevel, paragraph))
                        .atIndex(line.content.length)
                        .replaceParagraphLines(paragraph.lines.size)
                }
            }
            return BlockStart.none()
        }
    }

    private companion object {
        fun getAtxHeading(line: SourceLine): HeadingParser? {
            val scanner = Scanner.of(SourceLines.of(line))
            val level = scanner.matchMultiple('#')
            if (level == 0 || level > 6) return null
            if (!scanner.hasNext()) return HeadingParser(level, SourceLines.empty())
            val next = scanner.peek()
            if (!(next == ' ' || next == '\t')) return null
            scanner.whitespace()
            val start = scanner.position()
            var end = start
            var hashCanEnd = true
            while (scanner.hasNext()) {
                when (scanner.peek()) {
                    '#' -> if (hashCanEnd) {
                        scanner.matchMultiple('#')
                        val whitespace = scanner.whitespace()
                        if (scanner.hasNext()) end = scanner.position()
                        hashCanEnd = whitespace > 0
                    } else {
                        scanner.next()
                        end = scanner.position()
                    }
                    ' ', '\t' -> {
                        hashCanEnd = true
                        scanner.next()
                    }
                    else -> {
                        hashCanEnd = false
                        scanner.next()
                        end = scanner.position()
                    }
                }
            }
            val source = scanner.getSource(start, end)
            if (source.content.isEmpty()) return HeadingParser(level, SourceLines.empty())
            return HeadingParser(level, source)
        }

        fun getSetextHeadingLevel(line: CharSequence, index: Int): Int {
            when (line[index]) {
                '=' -> if (isSetextHeadingRest(line, index + 1, '=')) return 1
                '-' -> if (isSetextHeadingRest(line, index + 1, '-')) return 2
            }
            return 0
        }

        fun isSetextHeadingRest(line: CharSequence, index: Int, marker: Char): Boolean {
            val afterMarker = Characters.skip(marker, line, index, line.length)
            val afterSpace = Characters.skipSpaceTab(line, afterMarker, line.length)
            return afterSpace >= line.length
        }
    }
}

class HtmlBlockParser private constructor(private val closingPattern: Regex?) : AbstractBlockParser() {
    override val block = HtmlBlock()
    private var finished = false
    private var content: BlockContent? = BlockContent()

    override fun tryContinue(parserState: ParserState): BlockContinue? {
        if (finished) return BlockContinue.none()
        return if (parserState.isBlank && closingPattern == null) BlockContinue.none() else BlockContinue.atIndex(parserState.index)
    }

    override fun addLine(line: SourceLine) {
        content!!.add(line.content)
        if (closingPattern != null && closingPattern.containsMatchIn(line.content)) finished = true
    }

    override fun closeBlock() {
        block.literal = content!!.string
        content = null
    }

    class Factory : AbstractBlockParserFactory() {
        override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
            val nextNonSpace = state.nextNonSpaceIndex
            val line = state.line.content
            if (state.indent < 4 && line[nextNonSpace] == '<') {
                for (blockType in 1..7) {
                    if (blockType == 7 && (matchedBlockParser.matchedBlockParser.block is Paragraph || state.activeBlockParser.canHaveLazyContinuationLines)) continue
                    val opener = BLOCK_PATTERNS[blockType][0]!!
                    val closer = BLOCK_PATTERNS[blockType][1]
                    if (opener.containsMatchIn(line.subSequence(nextNonSpace, line.length))) {
                        return BlockStart.of(HtmlBlockParser(closer)).atIndex(state.index)
                    }
                }
            }
            return BlockStart.none()
        }
    }

    private companion object {
        const val TAGNAME = "[A-Za-z][A-Za-z0-9-]*"
        const val ATTRIBUTENAME = "[a-zA-Z_:][a-zA-Z0-9:._-]*"
        const val UNQUOTEDVALUE = "[^\"'=<>`\\x00-\\x20]+"
        const val SINGLEQUOTEDVALUE = "'[^']*'"
        const val DOUBLEQUOTEDVALUE = "\"[^\"]*\""
        const val ATTRIBUTEVALUE = "(?:$UNQUOTEDVALUE|$SINGLEQUOTEDVALUE|$DOUBLEQUOTEDVALUE)"
        const val ATTRIBUTEVALUESPEC = "(?:\\s*=\\s*$ATTRIBUTEVALUE)"
        const val ATTRIBUTE = "(?:\\s+$ATTRIBUTENAME$ATTRIBUTEVALUESPEC?)"
        // commonmark-java writes ATTRIBUTE*+ (possessive). Kotlin/Native's Regex gets possessive groups wrong (tested
        // 12-10: an email address no longer matched AutolinkInlineParser's EMAIL), so plain *, which matches the same
        // tags here: no shorter attribute or fewer attributes can be followed by \s*/?> where the longest could not.
        const val OPENTAG = "<$TAGNAME$ATTRIBUTE*\\s*/?>"
        const val CLOSETAG = "</$TAGNAME\\s*[>]"
        val I = setOf(RegexOption.IGNORE_CASE)

        val BLOCK_PATTERNS: Array<Array<Regex?>> = arrayOf(
            arrayOf(null, null),
            arrayOf(Regex("^<(?:script|pre|style|textarea)(?:\\s|>|$)", I), Regex("</(?:script|pre|style|textarea)>", I)),
            arrayOf(Regex("^<!--"), Regex("-->")),
            arrayOf(Regex("^<[?]"), Regex("\\?>")),
            arrayOf(Regex("^<![A-Za-z]"), Regex(">")),
            arrayOf(Regex("^<!\\[CDATA\\["), Regex("\\]\\]>")),
            arrayOf(
                Regex(
                    "^</?(?:" +
                        "address|article|aside|" +
                        "base|basefont|blockquote|body|" +
                        "caption|center|col|colgroup|" +
                        "dd|details|dialog|dir|div|dl|dt|" +
                        "fieldset|figcaption|figure|footer|form|frame|frameset|" +
                        "h1|h2|h3|h4|h5|h6|head|header|hr|html|" +
                        "iframe|" +
                        "legend|li|link|" +
                        "main|menu|menuitem|" +
                        "nav|noframes|" +
                        "ol|optgroup|option|" +
                        "p|param|" +
                        "search|section|summary|" +
                        "table|tbody|td|tfoot|th|thead|title|tr|track|" +
                        "ul" +
                        ")(?:\\s|[/]?[>]|$)",
                    I,
                ),
                null,
            ),
            arrayOf(Regex("^(?:$OPENTAG|$CLOSETAG)\\s*$", I), null),
        )
    }
}
