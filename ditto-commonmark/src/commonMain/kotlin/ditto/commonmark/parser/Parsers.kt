// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.parser

import ditto.commonmark.node.LinkReferenceDefinition
import ditto.commonmark.node.Node
import ditto.commonmark.parser.beta.InlineContentParserFactory
import ditto.commonmark.parser.beta.LinkProcessor
import ditto.commonmark.parser.delimiter.DelimiterProcessor
import kotlin.reflect.KClass

/** Parses a block's inline content into its children. */
fun interface InlineParser {
    fun parse(lines: SourceLines, node: Node)
}

/** What an inline parser is made with: the extensions' parsers, processors and markers, and the document's definitions. */
interface InlineParserContext {
    val customInlineContentParserFactories: List<InlineContentParserFactory>
    val customDelimiterProcessors: List<DelimiterProcessor>
    val customLinkProcessors: List<LinkProcessor>
    val customLinkMarkers: Set<Char>
    val maxInlineNesting: Int
    fun getLinkReferenceDefinition(label: String): LinkReferenceDefinition?
    fun <D : Any> getDefinition(type: KClass<D>, label: String): D?
}

fun interface InlineParserFactory {
    fun create(inlineParserContext: InlineParserContext): InlineParser
}

/** Changes the parsed document after parsing, as autolinking does. */
fun interface PostProcessor {
    fun process(node: Node): Node
}
