// Ported from IntelliJ IDEA 2025.3's Markdown plugin (intellij-community, tag idea/253.30387.90,
// plugins/markdown/core/src/org/intellij/plugins/markdown/lang/parser): MarkdownDefaultFlavour,
// MarkdownDefaultMarkerProcessor and the block providers it adds. Copyright 2000-2024 JetBrains s.r.o.,
// Apache License 2.0. Changes: IntelliJ platform types replaced by the plain library's; HTML generation left out.
package ditto.ide.markdown.intellij

import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.flavours.MarkdownFlavourDescriptor
import org.intellij.markdown.flavours.commonmark.CommonMarkMarkerProcessor
import org.intellij.markdown.flavours.gfm.GFMConstraints
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.flavours.gfm.StrikeThroughDelimiterParser
import org.intellij.markdown.flavours.gfm.table.GitHubTableMarkerProvider
import org.intellij.markdown.html.GeneratingProvider
import org.intellij.markdown.lexer.MarkdownLexer
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.LookaheadText
import org.intellij.markdown.parser.MarkerProcessor
import org.intellij.markdown.parser.MarkerProcessorFactory
import org.intellij.markdown.parser.ProductionHolder
import org.intellij.markdown.parser.constraints.MarkdownConstraints
import org.intellij.markdown.parser.constraints.getCharsEaten
import org.intellij.markdown.parser.markerblocks.MarkerBlock
import org.intellij.markdown.parser.markerblocks.MarkerBlockImpl
import org.intellij.markdown.parser.markerblocks.MarkerBlockProvider
import org.intellij.markdown.parser.markerblocks.impl.LinkReferenceDefinitionMarkerBlock
import org.intellij.markdown.parser.markerblocks.providers.AtxHeaderProvider
import org.intellij.markdown.parser.markerblocks.providers.BlockQuoteProvider
import org.intellij.markdown.parser.markerblocks.providers.CodeBlockProvider
import org.intellij.markdown.parser.markerblocks.providers.CodeFenceProvider
import org.intellij.markdown.parser.markerblocks.providers.HorizontalRuleProvider
import org.intellij.markdown.parser.markerblocks.providers.HtmlBlockProvider
import org.intellij.markdown.parser.markerblocks.providers.LinkReferenceDefinitionProvider
import org.intellij.markdown.parser.markerblocks.providers.ListMarkerProvider
import org.intellij.markdown.parser.markerblocks.providers.SetextHeaderProvider
import org.intellij.markdown.parser.sequentialparsers.SequentialParser
import org.intellij.markdown.parser.sequentialparsers.SequentialParserManager
import org.intellij.markdown.parser.sequentialparsers.impl.AutolinkParser
import org.intellij.markdown.parser.sequentialparsers.impl.BacktickParser
import org.intellij.markdown.parser.sequentialparsers.impl.EmphStrongDelimiterParser
import org.intellij.markdown.parser.sequentialparsers.EmphasisLikeParser
import org.intellij.markdown.parser.sequentialparsers.impl.ImageParser
import org.intellij.markdown.parser.sequentialparsers.impl.InlineLinkParser
import org.intellij.markdown.parser.sequentialparsers.impl.MathParser
import org.intellij.markdown.parser.sequentialparsers.impl.ReferenceLinkParser
import org.intellij.markdown.html.URI
import kotlin.math.min

/** IntelliJ's Markdown flavour: GFM with its own block providers and inline parser order. */
internal class IntelliJFlavour : MarkdownFlavourDescriptor {
    private val delegate = GFMFlavourDescriptor()

    override val markerProcessorFactory: MarkerProcessorFactory get() = IntelliJMarkerProcessor.Factory

    override val sequentialParserManager: SequentialParserManager = object : SequentialParserManager() {
        override fun getParserSequence(): List<SequentialParser> = listOf(
            AutolinkParser(listOf(MarkdownTokenTypes.AUTOLINK, GFMTokenTypes.GFM_AUTOLINK)),
            BacktickParser(),
            MathParser(),
            ImageParser(),
            InlineLinkParser(),
            ReferenceLinkParser(),
            EmphasisLikeParser(EmphStrongDelimiterParser(), StrikeThroughDelimiterParser()),
        )
    }

    override fun createInlinesLexer(): MarkdownLexer = delegate.createInlinesLexer()

    override fun createHtmlGeneratingProviders(linkMap: LinkMap, baseURI: URI?): Map<IElementType, GeneratingProvider> = emptyMap()
}

/** IntelliJ's marker processor: task-list checkboxes as tokens, and its list of block providers. */
internal class IntelliJMarkerProcessor(productionHolder: ProductionHolder, constraintsBase: MarkdownConstraints) :
    CommonMarkMarkerProcessor(productionHolder, constraintsBase) {
    override fun populateConstraintsTokens(pos: LookaheadText.Position, constraints: MarkdownConstraints, productionHolder: ProductionHolder) {
        if (constraints !is GFMConstraints || !constraints.hasCheckbox()) {
            super.populateConstraintsTokens(pos, constraints, productionHolder)
            return
        }
        val line = pos.currentLine
        var offset = pos.offsetInCurrentLine
        while (offset < line.length && line[offset] != '[') offset++
        if (offset == line.length) {
            super.populateConstraintsTokens(pos, constraints, productionHolder)
            return
        }
        check(constraints.types.isNotEmpty())
        val type = when (constraints.types.last()) {
            '>' -> MarkdownTokenTypes.BLOCK_QUOTE
            '.', ')' -> MarkdownTokenTypes.LIST_NUMBER
            else -> MarkdownTokenTypes.LIST_BULLET
        }
        val middleOffset = pos.offset - pos.offsetInCurrentLine + offset
        val endOffset = min(pos.offset - pos.offsetInCurrentLine + constraints.getCharsEaten(pos.currentLine), pos.nextLineOrEofOffset)
        productionHolder.addProduction(
            listOf(
                SequentialParser.Node(pos.offset..middleOffset, type),
                SequentialParser.Node(middleOffset..endOffset, GFMTokenTypes.CHECK_BOX),
            ),
        )
    }

    override fun getMarkerBlockProviders(): List<MarkerBlockProvider<StateInfo>> = listOf(
        CodeBlockProvider(),
        IntelliJCodeFenceProvider(),
        SetextHeaderProvider(),
        BlockQuoteProvider(),
        ListMarkerProvider(),
        HtmlBlockProvider(),
        DefinitionListMarkerProvider(),
        FrontMatterHeaderMarkerProvider(),
        HorizontalRuleProvider(),
        GitHubTableMarkerProvider(),
        AtxHeaderProvider(),
        CommentAwareLinkReferenceDefinitionProvider(),
    )

    object Factory : MarkerProcessorFactory {
        override fun createMarkerProcessor(productionHolder: ProductionHolder): MarkerProcessor<*> =
            IntelliJMarkerProcessor(productionHolder, GFMConstraints.BASE)
    }
}

/** Code fences, plus Azure's `::: mermaid` fences. */
internal class IntelliJCodeFenceProvider : CodeFenceProvider() {
    override fun obtainFenceOpeningInfo(pos: LookaheadText.Position, constraints: MarkdownConstraints): OpeningInfo? {
        if (!MarkerBlockProvider.isStartOfLineWithConstraints(pos, constraints)) return null
        val match = OPENING.find(pos.currentLineFromPosition) ?: return null
        val delimiter = match.groups[1]!!.value
        val info = match.groups[2]!!.value
        if (delimiter.startsWith(":::") && info.trim().lowercase() != "mermaid") return null
        return OpeningInfo(delimiter, info)
    }

    private companion object {
        val OPENING = Regex("^ {0,3}(~~~+|```+|:::+)([^`]*)$")
    }
}

/** Element types the ported providers add. */
internal object IntelliJTypes {
    val COMMENT: IElementType = MarkdownElementType("COMMENT")
    val COMMENT_VALUE: IElementType = MarkdownElementType("COMMENT_VALUE", true)
    val DEFINITION_LIST: IElementType = MarkdownElementType("DEFINITION_LIST")
    val TERM: IElementType = MarkdownElementType("TERM")
    val DEFINITION: IElementType = MarkdownElementType("DEFINITION")
    val DEFINITION_MARKER: IElementType = MarkdownElementType("DEFINITION_MARKER", isToken = true)
    val FRONT_MATTER_HEADER: IElementType = MarkdownElementType("FRONT_MATTER_HEADER")
    val FRONT_MATTER_HEADER_DELIMITER: IElementType = MarkdownElementType("FRONT_MATTER_HEADER_DELIMITER", isToken = true)
    val FRONT_MATTER_HEADER_CONTENT: IElementType = MarkdownElementType("FRONT_MATTER_HEADER_CONTENT", isToken = true)
}

/** Link reference definitions, with `[//]: # (comment)` titles parsed as comments. */
internal class CommentAwareLinkReferenceDefinitionProvider : MarkerBlockProvider<MarkerProcessor.StateInfo> {
    override fun createMarkerBlocks(position: LookaheadText.Position, productionHolder: ProductionHolder, stateInfo: MarkerProcessor.StateInfo): List<MarkerBlock> {
        if (!MarkerBlockProvider.isStartOfLineWithConstraints(position, stateInfo.currentConstraints)) return emptyList()
        val textFromPosition = position.originalText.subSequence(position.offset, position.originalText.length)
        val matchResult = LinkReferenceDefinitionProvider.matchLinkDefinition(textFromPosition, 0) ?: return emptyList()
        for ((index, range) in matchResult.withIndex()) {
            val type = when (index) {
                0 -> MarkdownElementTypes.LINK_LABEL
                1 -> MarkdownElementTypes.LINK_DESTINATION
                2 -> continue
                else -> error("There are no more than three groups in this regex")
            }
            productionHolder.addProduction(listOf(SequentialParser.Node(LinkReferenceDefinitionProvider.addToRangeAndWiden(range, position.offset), type)))
        }
        val matchLength = matchResult.last().last + 1
        matchResult.getOrNull(2)?.let { productionHolder.addProduction(processTitle(position, it)) }
        val endPosition = position.nextPosition(matchLength)
        if (endPosition != null && !LinkReferenceDefinitionProvider.isEndOfLine(endPosition)) return emptyList()
        return listOf(LinkReferenceDefinitionMarkerBlock(stateInfo.currentConstraints, productionHolder.mark(), endPosition = position.offset + matchLength))
    }

    private fun processTitle(position: LookaheadText.Position, titleRange: IntRange): List<SequentialParser.Node> {
        if (!position.currentLineFromPosition.startsWith("[//]: #")) {
            return listOf(SequentialParser.Node(LinkReferenceDefinitionProvider.addToRangeAndWiden(titleRange, position.offset), MarkdownElementTypes.LINK_TITLE))
        }
        val titlePosition = position.nextPosition(titleRange.first) ?: return emptyList()
        val text = position.textFromPosition.subSequence(titleRange)
        if (text.startsWith('(') && text.trimEnd().endsWith(')')) {
            val offset = titlePosition.offset
            val length = text.trimEnd().length
            return listOf(
                SequentialParser.Node(LinkReferenceDefinitionProvider.addToRangeAndWiden(titleRange, position.offset), IntelliJTypes.COMMENT),
                SequentialParser.Node(IntRange(offset, offset + 1), MarkdownTokenTypes.LPAREN),
                SequentialParser.Node(IntRange(offset + 1, offset + length - 1), IntelliJTypes.COMMENT_VALUE),
                SequentialParser.Node(IntRange(offset + length - 1, offset + length), MarkdownTokenTypes.RPAREN),
            )
        }
        return emptyList()
    }

    override fun interruptsParagraph(pos: LookaheadText.Position, constraints: MarkdownConstraints): Boolean = false
}

/** Definition lists: a term line followed by `: definition` lines. */
internal class DefinitionListMarkerProvider : MarkerBlockProvider<MarkerProcessor.StateInfo> {
    override fun createMarkerBlocks(position: LookaheadText.Position, productionHolder: ProductionHolder, stateInfo: MarkerProcessor.StateInfo): List<MarkerBlock> {
        val next = position.nextLinePosition() ?: return emptyList()
        if (!isDefinitionLine(next.currentLine)) {
            val afterNext = next.nextLinePosition() ?: return emptyList()
            if (!isDefinitionLine(afterNext.currentLine)) return emptyList()
        }
        return listOf(DefinitionListBlock(position, stateInfo.currentConstraints, productionHolder))
    }

    override fun interruptsParagraph(pos: LookaheadText.Position, constraints: MarkdownConstraints): Boolean = false

    companion object {
        fun isDefinitionLine(line: String): Boolean = line.trimStart(' ', '\t').startsWith(": ")
    }
}

internal class DefinitionListBlock(
    startPosition: LookaheadText.Position,
    constraints: MarkdownConstraints,
    private val productionHolder: ProductionHolder,
) : MarkerBlockImpl(constraints, productionHolder.mark()) {
    private var lastDefinitionStart: LookaheadText.Position? = null
    private var lastDefinitionNext: LookaheadText.Position? = null

    init {
        val range = startPosition.offset..startPosition.nextLineOrEofOffset
        productionHolder.addProduction(listOf(SequentialParser.Node(range, MarkdownElementTypes.PARAGRAPH), SequentialParser.Node(range, IntelliJTypes.TERM)))
    }

    override fun allowsSubBlocks(): Boolean = false

    override fun calcNextInterestingOffset(pos: LookaheadText.Position): Int = pos.nextLineOrEofOffset

    override fun doProcessToken(pos: LookaheadText.Position, currentConstraints: MarkdownConstraints): MarkerBlock.ProcessingResult {
        if (!DefinitionListMarkerProvider.isDefinitionLine(pos.currentLine)) {
            val line = pos.currentLine
            if (line.isEmpty() || line.all { it == ' ' || it == '\t' || it == '\n' }) {
                lastDefinitionStart?.let { addDefinition(it, lastDefinitionNext!!) }
                lastDefinitionStart = null
                lastDefinitionNext = null
                return MarkerBlock.ProcessingResult.CANCEL
            }
            return if (lastDefinitionStart == null) MarkerBlock.ProcessingResult.DEFAULT else {
                lastDefinitionNext = pos
                MarkerBlock.ProcessingResult.CANCEL
            }
        }
        lastDefinitionStart?.let { addDefinition(it, lastDefinitionNext!!) }
        lastDefinitionStart = pos
        lastDefinitionNext = pos
        return MarkerBlock.ProcessingResult.CANCEL
    }

    override fun acceptAction(action: MarkerBlock.ClosingAction): Boolean {
        if (action == MarkerBlock.ClosingAction.DONE || action == MarkerBlock.ClosingAction.DEFAULT) {
            lastDefinitionStart?.let { addDefinition(it, lastDefinitionNext!!) }
        }
        return super.acceptAction(action)
    }

    private fun addDefinition(start: LookaheadText.Position, current: LookaheadText.Position) {
        val from = start.offset + (start.charsToNonWhitespace() ?: 0)
        val end = current.nextLineOrEofOffset
        val markerEnd = from + 2
        productionHolder.addProduction(
            listOf(
                SequentialParser.Node(markerEnd..end, MarkdownElementTypes.PARAGRAPH),
                SequentialParser.Node(from..markerEnd, IntelliJTypes.DEFINITION_MARKER),
                SequentialParser.Node(from..end, IntelliJTypes.DEFINITION),
            ),
        )
    }

    override fun getDefaultAction(): MarkerBlock.ClosingAction = MarkerBlock.ClosingAction.DONE

    override fun getDefaultNodeType(): IElementType = IntelliJTypes.DEFINITION_LIST

    override fun isInterestingOffset(pos: LookaheadText.Position): Boolean = pos.offsetInCurrentLine == -1
}

/** Front matter (`---` YAML or `+++` TOML) at the very start of the document. */
internal class FrontMatterHeaderMarkerProvider : MarkerBlockProvider<MarkerProcessor.StateInfo> {
    override fun createMarkerBlocks(position: LookaheadText.Position, productionHolder: ProductionHolder, stateInfo: MarkerProcessor.StateInfo): List<MarkerBlock> {
        if (position.offset != 0) return emptyList()
        val line = position.currentLine
        return if (isYamlDashes(line) || isToml(line)) listOf(FrontMatterHeaderBlock(position, stateInfo.currentConstraints, productionHolder, line)) else emptyList()
    }

    override fun interruptsParagraph(pos: LookaheadText.Position, constraints: MarkdownConstraints): Boolean = false

    companion object {
        fun isYamlDashes(line: String) = line.length >= 3 && line.all { it == '-' }
        fun isYamlDots(line: String) = line.length >= 3 && line.all { it == '.' }
        fun isToml(line: String) = line.length >= 3 && line.all { it == '+' }
    }
}

internal class FrontMatterHeaderBlock(
    private val startPosition: LookaheadText.Position,
    constraints: MarkdownConstraints,
    private val productionHolder: ProductionHolder,
    private val opening: String,
) : MarkerBlockImpl(constraints, productionHolder.mark()) {
    private var lastContent: LookaheadText.Position? = null
    private var shouldClose = false

    init {
        val range = startPosition.offset..startPosition.nextLineOrEofOffset
        productionHolder.addProduction(listOf(SequentialParser.Node(range, IntelliJTypes.FRONT_MATTER_HEADER_DELIMITER)))
    }

    override fun allowsSubBlocks(): Boolean = false

    override fun calcNextInterestingOffset(pos: LookaheadText.Position): Int = pos.nextLineOrEofOffset

    override fun doProcessToken(pos: LookaheadText.Position, currentConstraints: MarkdownConstraints): MarkerBlock.ProcessingResult {
        if (shouldClose) return MarkerBlock.ProcessingResult.DEFAULT
        val line = pos.currentLine
        val closing = FrontMatterHeaderMarkerProvider.isYamlDashes(opening) && (FrontMatterHeaderMarkerProvider.isYamlDashes(line) || FrontMatterHeaderMarkerProvider.isYamlDots(line)) ||
            FrontMatterHeaderMarkerProvider.isToml(opening) && FrontMatterHeaderMarkerProvider.isToml(line)
        if (!closing) {
            lastContent = pos
            return MarkerBlock.ProcessingResult.CANCEL
        }
        val second = startPosition.nextLinePosition() ?: return MarkerBlock.ProcessingResult.PASS
        val contentStart = second.offset + (second.charsToNonWhitespace() ?: 0)
        val last = lastContent ?: return MarkerBlock.ProcessingResult.PASS
        val delimiterStart = pos.offset + (pos.charsToNonWhitespace() ?: 0)
        productionHolder.addProduction(
            listOf(
                SequentialParser.Node(contentStart..last.nextLineOrEofOffset, IntelliJTypes.FRONT_MATTER_HEADER_CONTENT),
                SequentialParser.Node(delimiterStart..pos.nextLineOrEofOffset, IntelliJTypes.FRONT_MATTER_HEADER_DELIMITER),
            ),
        )
        shouldClose = true
        return MarkerBlock.ProcessingResult.CANCEL
    }

    override fun getDefaultAction(): MarkerBlock.ClosingAction = MarkerBlock.ClosingAction.DONE

    override fun getDefaultNodeType(): IElementType = IntelliJTypes.FRONT_MATTER_HEADER

    override fun isInterestingOffset(pos: LookaheadText.Position): Boolean = pos.offsetInCurrentLine == -1
}
