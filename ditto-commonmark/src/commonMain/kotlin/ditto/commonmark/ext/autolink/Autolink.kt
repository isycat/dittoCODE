// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.ext.autolink

import ditto.commonmark.Extension
import ditto.commonmark.ext.autolink.internal.LinkExtractor
import ditto.commonmark.ext.autolink.internal.LinkSpan
import ditto.commonmark.ext.autolink.internal.LinkType
import ditto.commonmark.ext.autolink.internal.Span
import ditto.commonmark.node.AbstractVisitor
import ditto.commonmark.node.Link
import ditto.commonmark.node.Node
import ditto.commonmark.node.SourceSpan
import ditto.commonmark.node.Text
import ditto.commonmark.parser.Parser
import ditto.commonmark.parser.PostProcessor

/** The kinds of link the autolink extension finds. */
enum class AutolinkType { URL, EMAIL, WWW }

/**
 * Turns plain links in text into [Link]s: URLs ("https://example.com"), emails ("foo@example.com") and WWW addresses
 * ("www.example.com"); text already in a link is left as it is.
 */
class AutolinkExtension private constructor(private val linkTypes: Set<AutolinkType>) : Parser.ParserExtension {
    override fun extend(parserBuilder: Parser.Builder) {
        parserBuilder.postProcessor(AutolinkPostProcessor(linkTypes))
    }

    class Builder internal constructor() {
        private var linkTypes: Set<AutolinkType> = AutolinkType.entries.toSet()

        fun linkTypes(vararg linkTypes: AutolinkType): Builder = linkTypes(linkTypes.toSet())

        fun linkTypes(linkTypes: Set<AutolinkType>): Builder {
            require(linkTypes.isNotEmpty()) { "linkTypes must not be empty" }
            this.linkTypes = linkTypes.toSet()
            return this
        }

        fun build(): Extension = AutolinkExtension(linkTypes)
    }

    companion object {
        fun create(): Extension = builder().build()
        fun builder(): Builder = Builder()
    }
}

internal class AutolinkPostProcessor(linkTypes: Set<AutolinkType>) : PostProcessor {
    private val linkExtractor: LinkExtractor

    init {
        require(linkTypes.isNotEmpty()) { "linkTypes must not be empty" }
        linkExtractor = LinkExtractor(linkTypes.mapTo(HashSet()) {
            when (it) {
                AutolinkType.URL -> LinkType.URL
                AutolinkType.EMAIL -> LinkType.EMAIL
                AutolinkType.WWW -> LinkType.WWW
            }
        })
    }

    override fun process(node: Node): Node {
        node.accept(AutolinkVisitor())
        return node
    }

    private fun linkify(originalTextNode: Text) {
        val literal = originalTextNode.literal
        var lastNode: Node = originalTextNode
        val sourceSpans = originalTextNode.sourceSpans
        val sourceSpan = if (sourceSpans.size == 1) sourceSpans[0] else null

        val spans = linkExtractor.extractSpans(literal)
        while (spans.hasNext()) {
            val span = spans.next()
            if (lastNode === originalTextNode && !spans.hasNext() && span !is LinkSpan) {
                // Didn't find any links, don't bother changing existing node.
                return
            }
            val textNode = createTextNode(literal, span, sourceSpan)
            lastNode = if (span is LinkSpan) {
                val linkNode = Link(destination(span, textNode.literal), null)
                linkNode.appendChild(textNode)
                linkNode.sourceSpans = textNode.sourceSpans
                insertNode(linkNode, lastNode)
            } else {
                insertNode(textNode, lastNode)
            }
        }
        // Original node no longer needed
        originalTextNode.unlink()
    }

    private inner class AutolinkVisitor : AbstractVisitor() {
        var inLink = 0

        override fun visit(link: Link) {
            inLink++
            super.visit(link)
            inLink--
        }

        override fun visit(text: Text) {
            if (inLink == 0) linkify(text)
        }
    }

    private companion object {
        fun createTextNode(literal: String, span: Span, sourceSpan: SourceSpan?): Text {
            val textNode = Text(literal.substring(span.beginIndex, span.endIndex))
            if (sourceSpan != null) textNode.addSourceSpan(sourceSpan.subSpan(span.beginIndex, span.endIndex))
            return textNode
        }

        fun destination(linkSpan: LinkSpan, linkText: String): String = when (linkSpan.type) {
            LinkType.EMAIL -> "mailto:$linkText"
            // http, not https (https://github.github.com/gfm/#extended-www-autolink)
            LinkType.WWW -> "http://$linkText"
            LinkType.URL -> linkText
        }

        fun insertNode(node: Node, insertAfterNode: Node): Node {
            insertAfterNode.insertAfter(node)
            return node
        }
    }
}
