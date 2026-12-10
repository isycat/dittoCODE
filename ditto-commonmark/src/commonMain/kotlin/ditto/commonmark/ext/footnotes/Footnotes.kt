// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.ext.footnotes

import ditto.commonmark.node.Block
import ditto.commonmark.node.CustomBlock
import ditto.commonmark.node.CustomNode
import ditto.commonmark.node.DefinitionMap
import ditto.commonmark.node.LinkReferenceDefinition
import ditto.commonmark.parser.InlineParserContext
import ditto.commonmark.parser.Parser
import ditto.commonmark.parser.beta.LinkInfo
import ditto.commonmark.parser.beta.LinkProcessor
import ditto.commonmark.parser.beta.LinkResult
import ditto.commonmark.parser.beta.Scanner
import ditto.commonmark.parser.block.AbstractBlockParser
import ditto.commonmark.parser.block.BlockContinue
import ditto.commonmark.parser.block.BlockParserFactory
import ditto.commonmark.parser.block.BlockStart
import ditto.commonmark.parser.block.MatchedBlockParser
import ditto.commonmark.parser.block.ParserState
import ditto.commonmark.text.Characters

/** A footnote definition, `[^label]: text`, holding the footnote's blocks. */
class FootnoteDefinition(val label: String) : CustomBlock()

/** A reference to a footnote, `[^label]`, where a definition of that label exists. */
class FootnoteReference(val label: String) : CustomNode()

/** An inline footnote, `^[text]`, its text as children (only with [FootnotesExtension.Builder.inlineFootnotes]). */
class InlineFootnote : CustomNode()

/** Footnotes as GitHub has them: definitions `[^1]: text` and references `[^1]`. */
class FootnotesExtension private constructor(private val inlineFootnotes: Boolean) : Parser.ParserExtension {
    override fun extend(parserBuilder: Parser.Builder) {
        parserBuilder.customBlockParserFactory(FootnoteBlockParser.Factory()).linkProcessor(FootnoteLinkProcessor())
        if (inlineFootnotes) parserBuilder.linkMarker('^')
    }

    class Builder internal constructor() {
        private var inlineFootnotes = false

        fun inlineFootnotes(inlineFootnotes: Boolean): Builder {
            this.inlineFootnotes = inlineFootnotes
            return this
        }

        fun build(): FootnotesExtension = FootnotesExtension(inlineFootnotes)
    }

    companion object {
        fun create(): FootnotesExtension = builder().build()
        fun builder(): Builder = Builder()
    }
}

internal class FootnoteBlockParser(label: String) : AbstractBlockParser() {
    override val block: FootnoteDefinition = FootnoteDefinition(label)
    override val isContainer: Boolean get() = true
    override fun canContain(childBlock: Block): Boolean = true

    override fun tryContinue(parserState: ParserState): BlockContinue? = when {
        // Content indented by 4 is part of the footnote (instead of starting a new block).
        parserState.indent >= 4 -> BlockContinue.atColumn(4)
        // A blank line doesn't finish a footnote yet: a line indented by 4 after it is another paragraph of it.
        parserState.isBlank -> BlockContinue.atIndex(parserState.index)
        // Not continued, so other block parsers may interrupt the definition; where none applies (another
        // footnote included), the line is taken as a lazy continuation, as for a block quote.
        else -> BlockContinue.none()
    }

    override val definitions: List<DefinitionMap<*>>
        get() {
            val map = DefinitionMap(FootnoteDefinition::class)
            map.putIfAbsent(block.label, block)
            return listOf(map)
        }

    class Factory : BlockParserFactory {
        override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
            if (state.indent >= 4) return BlockStart.none()
            var index = state.nextNonSpaceIndex
            val content = state.line.content
            if (content[index] != '[' || index + 1 >= content.length) return BlockStart.none()
            index++
            if (content[index] != '^' || index + 1 >= content.length) return BlockStart.none()
            // Now at the first label character (if any)
            index++
            val labelStart = index
            while (index < content.length) {
                when (content[index]) {
                    ']' -> {
                        if (index > labelStart && index + 1 < content.length && content[index + 1] == ':') {
                            val label = content.subSequence(labelStart, index).toString()
                            // Spaces after the colon are skipped (not part of the content)
                            val afterSpaces = Characters.skipSpaceTab(content, index + 2, content.length)
                            return BlockStart.of(FootnoteBlockParser(label)).atIndex(afterSpaces)
                        }
                        return BlockStart.none()
                    }
                    ' ', '\r', '\n', '\u0000', '\t' -> return BlockStart.none()
                }
                index++
            }
            return BlockStart.none()
        }
    }
}

internal class FootnoteLinkProcessor : LinkProcessor {
    override fun process(linkInfo: LinkInfo, scanner: Scanner, context: InlineParserContext): LinkResult? {
        if (linkInfo.marker()?.literal == "^") {
            // An inline footnote like ^[footnote text]; the marker only comes where the extension's option is on.
            return LinkResult.wrapTextIn(InlineFootnote(), linkInfo.afterTextBracket()).includeMarker()
        }
        // An inline link can't be a footnote reference
        if (linkInfo.destination() != null) return LinkResult.none()
        val text = linkInfo.text(scanner)
        // A footnote reference starts with [^
        if (!text.startsWith("^")) return LinkResult.none()
        val label = linkInfo.label()
        // A label after the text that has a definition makes it a link, which takes preference: in `[^foo][bar]`
        // where `[bar]` has a definition, `[^foo]` is no footnote reference.
        if (label != null && context.getDefinition(LinkReferenceDefinition::class, label) != null) return LinkResult.none()
        val footnoteLabel = text.substring(1)
        // Without a definition it is ignored (as for link reference definitions). The definition parser already
        // checked the label's syntax.
        if (context.getDefinition(FootnoteDefinition::class, footnoteLabel) == null) return LinkResult.none()
        // Only the text part is consumed, never the label part; for `![` the `!` is left out (from the bracket).
        return LinkResult.replaceWith(FootnoteReference(footnoteLabel), linkInfo.afterTextBracket())
    }
}
