// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.ext.gfm.strikethrough

import ditto.commonmark.Extension
import ditto.commonmark.node.CustomNode
import ditto.commonmark.node.Delimited
import ditto.commonmark.node.Node
import ditto.commonmark.node.Nodes
import ditto.commonmark.node.SourceSpans
import ditto.commonmark.parser.Parser
import ditto.commonmark.parser.delimiter.DelimiterProcessor
import ditto.commonmark.parser.delimiter.DelimiterRun

/** A strikethrough node containing text and other inline nodes as children. */
class Strikethrough(private val delimiter: String?) : CustomNode(), Delimited {
    override val openingDelimiter: String? get() = delimiter
    override val closingDelimiter: String? get() = delimiter
}

/**
 * Extension for GFM strikethrough using `~` or `~~` (GitHub Flavored Markdown): `~~foo~~` or `~foo~` parse as a
 * [Strikethrough] node. With [Builder.requireTwoTildes], only the two-tilde form is.
 */
class StrikethroughExtension private constructor(builder: Builder) : Parser.ParserExtension {
    private val requireTwoTildes = builder.requireTwoTildes

    override fun extend(parserBuilder: Parser.Builder) {
        parserBuilder.customDelimiterProcessor(StrikethroughDelimiterProcessor(requireTwoTildes))
    }

    class Builder {
        internal var requireTwoTildes = false

        /** Whether two tilde characters (`~~`) are required for strikethrough, or one is enough. Default false. */
        fun requireTwoTildes(requireTwoTildes: Boolean): Builder {
            this.requireTwoTildes = requireTwoTildes
            return this
        }

        fun build(): Extension = StrikethroughExtension(this)
    }

    companion object {
        fun create(): Extension = builder().build()

        fun builder(): Builder = Builder()
    }
}

internal class StrikethroughDelimiterProcessor(private val requireTwoTildes: Boolean = false) : DelimiterProcessor {
    override val openingCharacter: Char get() = '~'
    override val closingCharacter: Char get() = '~'
    override val minLength: Int get() = if (requireTwoTildes) 2 else 1

    override fun process(openingRun: DelimiterRun, closingRun: DelimiterRun): Int {
        if (openingRun.length() == closingRun.length() && openingRun.length() <= 2) {
            // GitHub only accepts either one or two delimiters, but not a mix or more than that.
            val opener = openingRun.opener

            // Wrap nodes between delimiters in strikethrough.
            val delimiter = if (openingRun.length() == 1) opener.literal else opener.literal + opener.literal
            val strikethrough: Node = Strikethrough(delimiter)

            val sourceSpans = SourceSpans()
            sourceSpans.addAllFrom(openingRun.getOpeners(openingRun.length()))

            for (node in Nodes.between(opener, closingRun.closer)) {
                strikethrough.appendChild(node)
                sourceSpans.addAll(node.sourceSpans)
            }

            sourceSpans.addAllFrom(closingRun.getClosers(closingRun.length()))
            strikethrough.sourceSpans = sourceSpans.sourceSpans

            opener.insertAfter(strikethrough)

            return openingRun.length()
        }
        return 0
    }
}
