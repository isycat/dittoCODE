// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal

import ditto.commonmark.node.Block
import ditto.commonmark.node.DefinitionMap
import ditto.commonmark.node.Document
import ditto.commonmark.node.LinkReferenceDefinition
import ditto.commonmark.node.Text
import ditto.commonmark.parser.InlineParserContext
import ditto.commonmark.parser.beta.InlineContentParserFactory
import ditto.commonmark.parser.beta.LinkProcessor
import ditto.commonmark.parser.beta.Position
import ditto.commonmark.parser.block.AbstractBlockParser
import ditto.commonmark.parser.block.BlockContinue
import ditto.commonmark.parser.block.BlockParser
import ditto.commonmark.parser.block.BlockStart
import ditto.commonmark.parser.block.ParserState
import ditto.commonmark.parser.delimiter.DelimiterProcessor
import ditto.commonmark.parser.delimiter.DelimiterRun
import kotlin.reflect.KClass

class BlockContinueImpl(val newIndex: Int, val newColumn: Int, val isFinalize: Boolean) : BlockContinue()

class BlockStartImpl(val blockParsers: Array<out BlockParser>) : BlockStart() {
    var newIndex: Int = -1
        private set
    var newColumn: Int = -1
        private set
    internal var replaceParagraphLines: Int = 0
        private set
    internal var isReplaceActiveBlockParser: Boolean = false
        private set

    override fun atIndex(newIndex: Int): BlockStart {
        this.newIndex = newIndex
        return this
    }

    override fun atColumn(newColumn: Int): BlockStart {
        this.newColumn = newColumn
        return this
    }

    override fun replaceParagraphLines(lines: Int): BlockStart {
        require(lines >= 1) { "Lines must be >= 1" }
        replaceParagraphLines = lines
        return this
    }

    override fun replaceActiveBlockParser(): BlockStart {
        isReplaceActiveBlockParser = true
        return this
    }
}

internal class BlockContent() {
    private val sb = StringBuilder()
    private var lineCount = 0

    constructor(content: String) : this() {
        sb.append(content)
    }

    fun add(line: CharSequence) {
        if (lineCount != 0) sb.append('\n')
        sb.append(line)
        lineCount++
    }

    val string: String get() = sb.toString()
}

/** The definitions of a document, by type. */
class Definitions {
    private val definitionsByType = HashMap<KClass<*>, DefinitionMap<*>>()

    fun <D : Any> addDefinitions(definitionMap: DefinitionMap<D>) {
        val existingMap = getMap(definitionMap.type)
        if (existingMap == null) definitionsByType[definitionMap.type] = definitionMap else existingMap.addAll(definitionMap)
    }

    fun <V : Any> getDefinition(type: KClass<V>, label: String): V? = getMap(type)?.get(label)

    @Suppress("UNCHECKED_CAST")
    private fun <V : Any> getMap(type: KClass<V>): DefinitionMap<V>? = definitionsByType[type] as DefinitionMap<V>?
}

/** An opening bracket of a link or image, `[` or `![`, while its closing bracket is looked for. */
class Bracket private constructor(
    val markerNode: Text?,
    val markerPosition: Position?,
    val bracketNode: Text,
    val bracketPosition: Position,
    val contentPosition: Position,
    val previous: Bracket?,
    val previousDelimiter: Delimiter?,
) {
    var allowed: Boolean = true
    var bracketAfter: Boolean = false
    var contentNestingDepth: Int = 0

    companion object {
        fun link(bracketNode: Text, bracketPosition: Position, contentPosition: Position, previous: Bracket?, previousDelimiter: Delimiter?): Bracket =
            Bracket(null, null, bracketNode, bracketPosition, contentPosition, previous, previousDelimiter)

        fun withMarker(
            markerNode: Text,
            markerPosition: Position,
            bracketNode: Text,
            bracketPosition: Position,
            contentPosition: Position,
            previous: Bracket?,
            previousDelimiter: Delimiter?,
        ): Bracket = Bracket(markerNode, markerPosition, bracketNode, bracketPosition, contentPosition, previous, previousDelimiter)
    }
}

/** A run of delimiter characters, each its own text node, on the delimiter stack. */
class Delimiter(
    val characters: MutableList<Text>,
    val delimiterChar: Char,
    private val canOpen: Boolean,
    private val canClose: Boolean,
    var previous: Delimiter?,
) : DelimiterRun {
    var next: Delimiter? = null
    private val originalLength = characters.size

    override fun canOpen(): Boolean = canOpen
    override fun canClose(): Boolean = canClose
    override fun length(): Int = characters.size
    override fun originalLength(): Int = originalLength
    override val opener: Text get() = characters[characters.size - 1]
    override val closer: Text get() = characters[0]

    override fun getOpeners(length: Int): Iterable<Text> {
        require(length >= 1 && length <= length()) { "length must be between 1 and ${length()}, was $length" }
        return characters.subList(characters.size - length, characters.size)
    }

    override fun getClosers(length: Int): Iterable<Text> {
        require(length >= 1 && length <= length()) { "length must be between 1 and ${length()}, was $length" }
        return characters.subList(0, length)
    }
}

class DocumentBlockParser : AbstractBlockParser() {
    private val document = Document()
    override val isContainer: Boolean get() = true
    override fun canContain(childBlock: Block): Boolean = true
    override val block: Document get() = document
    override fun tryContinue(parserState: ParserState): BlockContinue = BlockContinue.atIndex(parserState.index)
}

class InlineParserContextImpl(
    override val customInlineContentParserFactories: List<InlineContentParserFactory>,
    override val customDelimiterProcessors: List<DelimiterProcessor>,
    override val customLinkProcessors: List<LinkProcessor>,
    override val customLinkMarkers: Set<Char>,
    override val maxInlineNesting: Int,
    private val definitions: Definitions,
) : InlineParserContext {
    override fun getLinkReferenceDefinition(label: String): LinkReferenceDefinition? = definitions.getDefinition(LinkReferenceDefinition::class, label)
    override fun <D : Any> getDefinition(type: KClass<D>, label: String): D? = definitions.getDefinition(type, label)
}

/** Several processors of one delimiter character, each for runs of a minimum length, the longest first. */
internal class StaggeredDelimiterProcessor(private val delim: Char) : DelimiterProcessor {
    override var minLength: Int = 0
        private set
    private val processors = ArrayList<DelimiterProcessor>()

    override val openingCharacter: Char get() = delim
    override val closingCharacter: Char get() = delim

    fun add(dp: DelimiterProcessor) {
        val len = dp.minLength
        var added = false
        for (i in processors.indices) {
            val p = processors[i]
            val pLen = p.minLength
            if (len > pLen) {
                processors.add(i, dp)
                added = true
                break
            } else if (len == pLen) {
                throw IllegalArgumentException("Cannot add two delimiter processors for char '$delim' and minimum length $len; conflicting processors: $p, $dp")
            }
        }
        if (!added) {
            processors.add(dp)
            minLength = len
        }
    }

    private fun findProcessor(len: Int): DelimiterProcessor {
        for (p in processors) if (p.minLength <= len) return p
        return processors.first()
    }

    override fun process(openingRun: DelimiterRun, closingRun: DelimiterRun): Int = findProcessor(openingRun.length()).process(openingRun, closingRun)
}
