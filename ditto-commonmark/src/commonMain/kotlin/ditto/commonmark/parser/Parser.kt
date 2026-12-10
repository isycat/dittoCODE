// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.parser

import ditto.commonmark.Extension
import ditto.commonmark.internal.Definitions
import ditto.commonmark.internal.DocumentParser
import ditto.commonmark.internal.InlineParserContextImpl
import ditto.commonmark.internal.InlineParserImpl
import ditto.commonmark.node.Block
import ditto.commonmark.node.Node
import ditto.commonmark.parser.beta.InlineContentParserFactory
import ditto.commonmark.parser.beta.LinkProcessor
import ditto.commonmark.parser.block.BlockParserFactory
import ditto.commonmark.parser.delimiter.DelimiterProcessor
import kotlin.reflect.KClass

/**
 * Parses input text to a tree of nodes.
 *
 * Start with the [builder] method, configure the parser and build it. Example:
 * ```
 * val parser = Parser.builder().build()
 * val document = parser.parse("input text")
 * ```
 */
class Parser private constructor(builder: Builder) {
    private val blockParserFactories: List<BlockParserFactory> =
        DocumentParser.calculateBlockParserFactories(builder.blockParserFactories, builder.enabledBlockTypes)
    private val inlineParserFactory: InlineParserFactory = builder.getInlineParserFactory()
    private val postProcessors: List<PostProcessor> = builder.postProcessors.toList()
    private val inlineContentParserFactories: List<InlineContentParserFactory> = builder.inlineContentParserFactories.toList()
    private val delimiterProcessors: List<DelimiterProcessor> = builder.delimiterProcessors.toList()
    private val linkProcessors: List<LinkProcessor> = builder.linkProcessors.toList()
    private val linkMarkers: Set<Char> = builder.linkMarkers.toSet()
    private val includeSourceSpans: IncludeSourceSpans = builder.includeSourceSpans
    private val maxOpenBlockParsers: Int = builder.maxOpenBlockParsers
    private val maxInlineNesting: Int = builder.maxInlineNesting

    init {
        // Try to construct an inline parser. Invalid configuration might result in an exception, which we want to
        // detect as soon as possible.
        val context = InlineParserContextImpl(
            inlineContentParserFactories,
            delimiterProcessors,
            linkProcessors,
            linkMarkers,
            maxInlineNesting,
            Definitions(),
        )
        inlineParserFactory.create(context)
    }

    /**
     * Parse the specified input text into a tree of nodes.
     *
     * This method is thread-safe (a new parser state is used for each invocation).
     */
    fun parse(input: String): Node {
        val documentParser = createDocumentParser()
        val document = documentParser.parse(input)
        return postProcess(document)
    }

    private fun createDocumentParser(): DocumentParser = DocumentParser(
        blockParserFactories,
        inlineParserFactory,
        inlineContentParserFactories,
        delimiterProcessors,
        linkProcessors,
        linkMarkers,
        includeSourceSpans,
        maxOpenBlockParsers,
        maxInlineNesting,
    )

    private fun postProcess(document: Node): Node {
        var result = document
        for (postProcessor in postProcessors) result = postProcessor.process(result)
        return result
    }

    /** Builder for configuring a [Parser]. */
    class Builder {
        internal val blockParserFactories = ArrayList<BlockParserFactory>()
        internal val inlineContentParserFactories = ArrayList<InlineContentParserFactory>()
        internal val delimiterProcessors = ArrayList<DelimiterProcessor>()
        internal val linkProcessors = ArrayList<LinkProcessor>()
        internal val postProcessors = ArrayList<PostProcessor>()
        internal val linkMarkers = HashSet<Char>()
        internal var enabledBlockTypes: Set<KClass<out Block>> = DocumentParser.defaultBlockParserTypes
        private var inlineParserFactory: InlineParserFactory? = null
        internal var includeSourceSpans = IncludeSourceSpans.NONE
        internal var maxOpenBlockParsers = 100
        internal var maxInlineNesting = 100

        /** The configured [Parser]. */
        fun build(): Parser = Parser(this)

        /** [extensions] extensions to use on this parser */
        fun extensions(extensions: Iterable<Extension>): Builder {
            for (extension in extensions) {
                if (extension is ParserExtension) extension.extend(this)
            }
            return this
        }

        /**
         * Describe the list of markdown features the parser will recognize and parse.
         *
         * By default, CommonMark will recognize and parse the following set of "block" elements: Heading (`#`),
         * HtmlBlock (`<html></html>`), ThematicBreak (Horizontal Rule) (`---`), FencedCodeBlock (`````), IndentedCodeBlock,
         * BlockQuote (`>`), ListBlock (Ordered / Unordered List) (`1. / *`).
         *
         * To parse only a subset of the features listed above, pass a list of each feature's associated [Block] class.
         */
        fun enabledBlockTypes(enabledBlockTypes: Set<KClass<out Block>>): Builder {
            DocumentParser.checkEnabledBlockTypes(enabledBlockTypes)
            this.enabledBlockTypes = enabledBlockTypes
            return this
        }

        /**
         * Whether to calculate source positions for parsed nodes. By default, no source spans are calculated: a parse
         * with [IncludeSourceSpans.BLOCKS] gives block nodes their spans, with [IncludeSourceSpans.BLOCKS_AND_INLINES]
         * inline nodes too.
         */
        fun includeSourceSpans(includeSourceSpans: IncludeSourceSpans): Builder {
            this.includeSourceSpans = includeSourceSpans
            return this
        }

        /**
         * Limit how many block parsers can be open (nested) at the same time; past it, further block starts are
         * parsed as text. Protects against stack overflows in renderers and other recursive consumers with deeply
         * nested input. Default 100.
         */
        fun maxOpenBlockParsers(maxOpenBlockParsers: Int): Builder {
            require(maxOpenBlockParsers >= 0) { "maxOpenBlockParsers must be >= 0" }
            this.maxOpenBlockParsers = maxOpenBlockParsers
            return this
        }

        /**
         * Limit how deeply inline nodes (emphasis, links, images and the like) can be nested; delimiters and brackets
         * that would nest deeper are parsed as text. Default 100; [Int.MAX_VALUE] for no limit.
         */
        fun maxInlineNesting(maxInlineNesting: Int): Builder {
            require(maxInlineNesting >= 0) { "maxInlineNesting must be >= 0" }
            this.maxInlineNesting = maxInlineNesting
            return this
        }

        /**
         * Add a custom block parser factory. Note that custom factories are applied *before* the built-in factories.
         * This is so that extensions can change how some syntax is parsed that would otherwise be handled by built-in
         * factories.
         */
        fun customBlockParserFactory(blockParserFactory: BlockParserFactory): Builder {
            blockParserFactories.add(blockParserFactory)
            return this
        }

        /** Add a factory for a custom inline content parser, for extending inline parsing or overriding built-in parsing. */
        fun customInlineContentParserFactory(inlineContentParserFactory: InlineContentParserFactory): Builder {
            inlineContentParserFactories.add(inlineContentParserFactory)
            return this
        }

        /** Add a custom delimiter processor for inline parsing. */
        fun customDelimiterProcessor(delimiterProcessor: DelimiterProcessor): Builder {
            delimiterProcessors.add(delimiterProcessor)
            return this
        }

        /** Add a custom link/image processor for inline parsing. */
        fun linkProcessor(linkProcessor: LinkProcessor): Builder {
            linkProcessors.add(linkProcessor)
            return this
        }

        /** Add a custom link marker for link processing. A link marker is a character like `!` which, if it appears before the `[` of a link, changes the meaning of the link. */
        fun linkMarker(linkMarker: Char): Builder {
            linkMarkers.add(linkMarker)
            return this
        }

        fun postProcessor(postProcessor: PostProcessor): Builder {
            postProcessors.add(postProcessor)
            return this
        }

        /** Overrides the parser used for inline markdown processing. */
        fun inlineParserFactory(inlineParserFactory: InlineParserFactory?): Builder {
            this.inlineParserFactory = inlineParserFactory
            return this
        }

        internal fun getInlineParserFactory(): InlineParserFactory = inlineParserFactory ?: InlineParserFactory { InlineParserImpl(it) }
    }

    /** Extension for [Parser]. */
    fun interface ParserExtension : Extension {
        fun extend(parserBuilder: Builder)
    }

    companion object {
        /** A builder for configuring a [Parser]. */
        fun builder(): Builder = Builder()
    }
}
