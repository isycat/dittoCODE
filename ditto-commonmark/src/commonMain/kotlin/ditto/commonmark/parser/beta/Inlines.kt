// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.parser.beta

import ditto.commonmark.internal.inline.LinkResultImpl
import ditto.commonmark.internal.inline.ParsedInlineImpl
import ditto.commonmark.node.Node
import ditto.commonmark.node.Text
import ditto.commonmark.parser.InlineParserContext

/** Parses inline content that starts with one of its factory's trigger characters. */
fun interface InlineContentParser {
    /** What it parsed at the scanner's position, or null for nothing (the scanner is then put back). */
    fun tryParse(inlineParserState: InlineParserState): ParsedInline?
}

interface InlineContentParserFactory {
    val triggerCharacters: Set<Char>
    fun create(): InlineContentParser
}

interface InlineParserState {
    fun scanner(): Scanner
}

/** A parsed link or image's parts, for a [LinkProcessor] to make a node of. */
interface LinkInfo {
    fun marker(): Text?
    fun openingBracket(): Text
    fun text(scanner: Scanner): String
    fun label(): String?
    fun destination(): String?
    fun title(): String?
    fun afterTextBracket(): Position
}

fun interface LinkProcessor {
    fun process(linkInfo: LinkInfo, scanner: Scanner, context: InlineParserContext): LinkResult?
}

/** What a [LinkProcessor] made of a link: its text wrapped in a node, or the whole replaced by one. */
interface LinkResult {
    fun includeMarker(): LinkResult

    companion object {
        fun none(): LinkResult? = null
        fun wrapTextIn(node: Node, position: Position): LinkResult = LinkResultImpl(LinkResultImpl.Type.WRAP, node, position)
        fun replaceWith(node: Node, position: Position): LinkResult = LinkResultImpl(LinkResultImpl.Type.REPLACE, node, position)
    }
}

/** A node an [InlineContentParser] parsed, and where the scanner goes on after it. */
interface ParsedInline {
    companion object {
        fun none(): ParsedInline? = null
        fun of(node: Node, position: Position): ParsedInline = ParsedInlineImpl(node, position)
    }
}
