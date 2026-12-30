package ditto.ide.markdown

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import com.isycat.compose.ditto.Checkbox
import com.isycat.compose.ditto.DittoIcons
import ditto.ide.BAR_ROOM
import ditto.ide.DittoParts
import androidx.compose.ui.focus.focusProperties
import ditto.ide.LocalDocumentFoot
import ditto.ide.LocalStatusRoom
import ditto.ide.LocalSwitchRoom
import toolkit.text.loc
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import ditto.commonmark.ext.footnotes.FootnoteDefinition
import ditto.commonmark.ext.footnotes.FootnoteReference
import ditto.commonmark.ext.gfm.strikethrough.Strikethrough
import ditto.commonmark.ext.gfm.tables.TableBlock
import ditto.commonmark.ext.gfm.tables.TableCell
import ditto.commonmark.ext.gfm.tables.TableHead
import ditto.commonmark.ext.gfm.tables.TableRow
import ditto.commonmark.ext.task.list.items.TaskListItemMarker
import ditto.commonmark.node.BlockQuote
import ditto.commonmark.node.BulletList
import ditto.commonmark.node.Code
import ditto.commonmark.node.Emphasis
import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.HardLineBreak
import ditto.commonmark.node.Heading
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.HtmlInline
import ditto.commonmark.node.Image as ImageNode
import ditto.commonmark.node.IndentedCodeBlock
import ditto.commonmark.node.Link
import ditto.commonmark.node.LinkReferenceDefinition
import ditto.commonmark.node.ListBlock
import ditto.commonmark.node.ListItem
import ditto.commonmark.node.Node
import ditto.commonmark.node.OrderedList
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.SoftLineBreak
import ditto.commonmark.node.StrongEmphasis
import ditto.commonmark.node.Text as TextNode
import ditto.commonmark.node.ThematicBreak
import ditto.ide.CodeBlockView
import ditto.ide.Disk
import ditto.ide.LanguageModule
import ditto.ide.WeakKeyMap
import ditto.ide.WebFetch
import ditto.ide.code.CodeColours
import ditto.ide.code.CodeTheme
import ditto.ide.code.EditorPalette
import ditto.ide.code.LaneBar
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import ditto.ide.code.SelectableText
import ditto.ide.code.StyledLexer
import ditto.ide.code.TokenStyle
import ditto.ide.getOrPut
import ditto.ide.pictures.Picture
import ditto.ide.pictures.playing
import ditto.ide.textmate.TextMateWarmup
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.AnimationDisposalMode
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image as SkiaImage
import toolkit.files.FilePath
import toolkit.ui.middleButtonAutoScroll

/** What a [MarkdownView] has read: its [document], and the text it is of ([readText]); null for both until the first is read. */
class MarkdownViewState {
    var document: Node? by mutableStateOf(null)
        private set
    var readText: String? by mutableStateOf(null)
        private set

    /** The sections opened and closed by hand, by their keys. */
    internal val sections = mutableStateMapOf<String, Boolean>()

    internal fun read(text: String, document: Node) {
        this.document = document
        readText = text
    }
}

/**
 * Markdown rendered as GitHub renders it ([MarkdownLook]): blocks laid out as Chromium lays out GitHub's HTML for the
 * file in its `markdown-body` styles (github-markdown-css 5.9.0), at fractions of a pixel,
 * their margins collapsing as CSS's do, a block at a time as it scrolls into sight, the text selectable. Code blocks are
 * coloured by the code theme as the code editor colours their language. [text] is read off the interface's thread, and
 * [state] holds what it read; [base] is the directory relative links and images are found from; [onLink] is told of a link
 * clicked.
 */
@Composable
fun MarkdownView(
    text: String,
    theme: CodeTheme,
    modifier: Modifier = Modifier,
    base: FilePath? = null,
    state: MarkdownViewState = remember { MarkdownViewState() },
    /** What runs its code blocks, where they can run. */
    cells: Notebook? = null,
    onLink: (String) -> Unit = {},
) {
    val look = remember(theme) { MarkdownLook.of(theme) }
    LaunchedEffect(text) {
        val read = withContext(Dispatchers.Default) { Markdown.parse(text) }
        state.read(text, read)
    }
    val document = state.document
    val blocks = remember(document) { document?.let(::topBlocks).orEmpty() }
    val list = rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val currentBlocks by androidx.compose.runtime.rememberUpdatedState(blocks)
    // A footnote's reference and its back-link scroll to each other; any other link is the host's to follow.
    // The same function whatever the host's, which may be a new one at each key: every block is given it.
    val currentOnLink by androidx.compose.runtime.rememberUpdatedState(onLink)
    val follow = remember {
        { link: String -> footnoteTarget(currentBlocks, link)?.let { (index, _) -> scope.launch { list.animateScrollToItem(index) } } ?: currentOnLink(link); Unit }
    }
    // Asked once here, not by each block: until a block is run, none does anything for it.
    val ran = cells?.started == true
    val context = remember(look, theme, base, follow, state, cells, ran) { RenderContext(look, Page(theme, base, follow, cells, ran), sections = state.sections) }
    // Where each block begins, at fractions of a pixel, as the blocks before it were laid out: each is drawn from the
    // whole pixel nearest, so code lines of 19.72 px do not lose a pixel every few lines as whole-pixel blocks would.
    val starts = remember(document) { BlockStarts() }
    val scrollbar = remember(list) { MarkdownScrollbar(list) }
    val lineStarts = remember(text) { lineStarts(text) }
    val laneBlocks = remember(blocks, lineStarts) {
        LaneBlocks.of(blocks, { blocks[it] }, { startOf(blocks[it]) }, { endOf(blocks[it]) }) { offset -> lineAt(lineStarts, offset) }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    androidx.compose.runtime.SideEffect {
        scrollbar.blocks = laneBlocks
        scrollbar.palette = theme.palette
        scrollbar.density = density
        scrollbar.lineHeight = look.lineHeight * density
    }
    Box(modifier.background(look.background).markdownScrollbar(scrollbar)) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 0)
        androidx.compose.runtime.CompositionLocalProvider(LocalMarkdownTextMeasurer provides measurer) {
            SelectableText {
                LazyColumn(Modifier.fillMaxSize().middleButtonAutoScroll(list), state = list, contentPadding = pagePadding(ran)) {
                    itemsIndexed(blocks, contentType = { _, block -> blockContentType(block) }) { index, block ->
                        TopBlock(index, starts, context.gapAbove(seenBefore(index) { blocks.getOrNull(it) }, block), 0f) { exact -> Block(block, context, Nest(), exact) }
                    }
                }
            }
        }
    }
}

/** Stable composition slot type for [LazyColumn] reuse across blocks of matching structure. */
internal fun blockContentType(node: Node): Int = when (node) {
    is Paragraph -> 0
    is Heading -> if (node.level <= 2) 1 else 2
    is FencedCodeBlock, is IndentedCodeBlock -> 3
    is BulletList, is OrderedList -> 4
    is BlockQuote -> 5
    is TableBlock -> 6
    is HtmlTable -> 7
    is HtmlDetails -> 8
    is ThematicBreak -> 9
    is Gap -> 10
    is Pending -> 11
    else -> 12
}

/**
 * One of the document's blocks in its list, [above] and [below] it the margins that stand there: as tall as takes it,
 * at its exact height, from where the last ended to where it ends, rounded to the pixel at both ends.
 */
@Composable
internal fun TopBlock(index: Int, starts: BlockStarts, above: Float, below: Float, content: @Composable (Exact) -> Unit) {
    val exact = remember { Exact() }
    Layout(content = { Box(Modifier.then(ExactData(exact))) { content(exact) } }) { measurables, constraints ->
        val start = starts.at[index] ?: 0f
        val top = above * density
        // Where it stands is known before it is measured, so what it holds is placed from there.
        exact.origin = start + top
        val placeable = measurables.single().measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val height = exact.heightOr(placeable.height) * density
        val end = start + top + height + below * density
        starts.at[index + 1] = end
        val firstPixel = start.roundToInt()
        layout(constraints.maxWidth, end.roundToInt() - firstPixel) {
            placeable.place(0, (start + top).roundToInt() - firstPixel)
        }
    }
}

/** Room round the document, as GitHub's file view pads its `markdown-body`: 32 px each side. */
private val PAGE_PADDING = androidx.compose.foundation.layout.PaddingValues(32.dp)

/** [PAGE_PADDING], and room for what floats over the document: the switch over its top, and over its foot what is said of it and, once a block of it [ran], [RunBar]. */
@Composable
internal fun pagePadding(ran: Boolean): androidx.compose.foundation.layout.PaddingValues {
    val top = maxOf(32.dp, LocalSwitchRoom.current)
    val bottom = if (ran) BAR_ROOM + LocalDocumentFoot.current.lift else maxOf(32.dp, LocalStatusRoom.current)
    if (top == 32.dp && bottom == 32.dp) return PAGE_PADDING
    return remember(top, bottom) { androidx.compose.foundation.layout.PaddingValues(start = 32.dp, top = top, end = 32.dp, bottom = bottom) }
}

/**
 * The gap above a top-level [block], [previous] the one before it: the margins between collapsed, none above the first
 * (GitHub's `.markdown-body > :first-child`). Nothing stands below the last (`> :last-child`), only the page's padding.
 */
internal fun RenderContext.gapAbove(previous: Node?, block: Node): Float =
    if (previous == null || NotebookOutput.isMarker(block)) 0f else collapse(margins(previous, Nest()).bottom, margins(block, Nest()).top)

/** Fractional pixel start of each top-level block, recorded as the blocks before it are laid out. */
@androidx.compose.runtime.Stable
/** Where each line of [text] begins, as offsets. */
internal fun lineStarts(text: CharSequence): IntArray {
    var count = 1
    for (c in text) if (c == '\n') count++
    val starts = IntArray(count)
    var line = 1
    for (i in text.indices) if (text[i] == '\n') starts[line++] = i + 1
    return starts
}

/** The line of [starts] that [offset] is on. */
internal fun lineAt(starts: IntArray, offset: Int): Int {
    var low = 0
    var high = starts.size - 1
    while (low < high) {
        val middle = (low + high + 1) ushr 1
        if (starts[middle] <= offset) low = middle else high = middle - 1
    }
    return low
}

internal class BlockStarts {
    val at = HashMap<Int, Float>()
}

/**
 * A block's height in CSS pixels, at fractions of a pixel, as it last laid out, which its whole-pixel size rounds; and
 * where its top stands in the document, in pixels at fractions of one, as its parent places it: what it holds is placed
 * at the pixel nearest its own place in the document, as the browser rounds, not by rounding at every level.
 */
internal class Exact {
    var height = Float.NaN
    var origin = 0f

    fun heightOr(pixels: Int): Float = if (height.isNaN()) pixels.toFloat() else height
}

/** Hands a block's [Exact] to the column laying it out. */
private class ExactData(val exact: Exact) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = exact
}

/** The document's blocks in order, footnotes' definitions gathered at the end as GitHub gathers them. */
internal fun topBlocks(document: Node): List<Node> {
    val blocks = ArrayList<Node>()
    val footnotes = ArrayList<FootnoteDefinition>()
    for (child in children(document)) if (child is FootnoteDefinition) footnotes += child else blocks += child
    val grouped = HtmlTables.group(blocks)
    return if (footnotes.isEmpty()) grouped else grouped + Footnotes(footnotes)
}

/** GitHub's anchors: a footnote's, which its references link to, and its first reference's, which it links back to. */
internal fun footnoteAnchor(label: String) = "$FOOTNOTE_ANCHOR$label"
internal fun referenceAnchor(label: String) = "$REFERENCE_ANCHOR$label"
private const val FOOTNOTE_ANCHOR = "#user-content-fn-"
private const val REFERENCE_ANCHOR = "#user-content-fnref-"

/**
 * Where [link] points among [blocks], the document's top-level blocks, where it is a footnote's anchor or its first
 * reference's: the top-level block's index and the node itself; null for any other link.
 */
internal fun footnoteTarget(blocks: List<Node>, link: String): Pair<Int, Node>? = when {
    link.startsWith(FOOTNOTE_ANCHOR) -> {
        val label = link.removePrefix(FOOTNOTE_ANCHOR)
        blocks.withIndex().firstNotNullOfOrNull { (index, block) -> (block as? Footnotes)?.definitions?.firstOrNull { it.label == label }?.let { index to it } }
    }
    link.startsWith(REFERENCE_ANCHOR) -> {
        val label = link.removePrefix(REFERENCE_ANCHOR)
        fun find(node: Node): Node? = if (node is FootnoteReference && node.label == label) node else children(node).firstNotNullOfOrNull(::find)
        blocks.withIndex().firstNotNullOfOrNull { (index, block) -> if (block is Footnotes) null else find(block)?.let { index to it } }
    }
    else -> null
}

/** The footnotes' section, drawn after the rest. */
internal class Footnotes(val definitions: List<FootnoteDefinition>) : ditto.commonmark.node.CustomBlock()

private fun children(node: Node): List<Node> = generateSequence(node.firstChild) { it.next }.toList()

internal fun collapse(a: Float, b: Float): Float = max(a, b)

/**
 * Where a block stands among lists: how deep in bulleted lists, for their markers' shapes, how its list is set, and
 * how deep in lists of either kind, for ordered lists' numbering.
 */
internal data class Nest(val bullets: Int = 0, val tight: Boolean = false, val inItem: Boolean = false, val lists: Int = 0)

/** The gap GitHub keeps below a block (1rem), and above a heading and either side of a rule (1.5rem). */
private const val BLOCK_GAP = 16f
private const val HEADING_GAP = 24f

/** A block's margins above and below, once those of its first and last children have collapsed through it. */
internal data class Margins(val top: Float, val bottom: Float)

/** What every block of a view is drawn with: the code theme, the link base directory, what a link does. */
@androidx.compose.runtime.Stable
internal class Page(
    val theme: CodeTheme,
    val base: FilePath?,
    val onLink: (String) -> Unit,
    /** What runs the document's code blocks, where they can run. */
    val notebook: Notebook? = null,
    /** Whether a block of it was run ([Notebook.started]): until then its blocks compose, lay out and draw as if none could. */
    val ran: Boolean = false,
)

/** Shared rendering inputs: look, the view's [page]. In the live view, [live] is the block being rendered. */
@androidx.compose.runtime.Stable
internal class RenderContext(
    val look: MarkdownLook,
    val page: Page,
    val live: LiveBlock? = null,
    private val cache: WeakKeyMap<Node, Margins> = WeakKeyMap(),
    /** The preview's sections opened and closed by hand, by their keys. */
    private val sections: MutableMap<String, Boolean> = mutableStateMapOf(),
    /** Whether a link is only drawn as one: the live view's HTML text, where a click places the caret. */
    val linksStill: Boolean = false,
) {
    val theme: CodeTheme get() = page.theme
    val base: FilePath? get() = page.base
    val onLink: (String) -> Unit get() = page.onLink

    /** Whether [details] is open: as it was last clicked, else as its tag says; in the live view also with a caret in it. */
    fun isOpen(details: HtmlDetails): Boolean = if (live != null) live.state.isOpen(details, live.entry.shift) else sections[details.key] ?: details.open

    /** Opens [details], or closes it. */
    fun toggle(details: HtmlDetails) {
        if (live != null) live.state.toggle(details, live.entry.shift) else sections[details.key] = !isOpen(details)
    }

    /** A copy for rendering [block] of the live view (shares the margin cache). */
    fun inBlock(block: LiveBlock): RenderContext = RenderContext(look, page, block, cache, sections)

    /** A copy rendering in [look] (shares the margin cache). */
    fun withLook(look: MarkdownLook): RenderContext = RenderContext(look, page, live, cache, sections)

    /** A copy rendering as the preview does, as no live block (shares the margin cache). */
    fun withoutLive(): RenderContext = if (live == null) this else RenderContext(look, page, null, cache, sections, linksStill = true)

    fun margins(node: Node, nest: Nest): Margins = cache.getOrPut(node) {
        // GitHub's: blocks keep 1rem below them and nothing above; headings 1.5rem above.
        when (node) {
            // A blank line with the caret on it is laid out as an empty paragraph.
            is Gap -> Margins(0f, BLOCK_GAP)
            is Heading -> Margins(HEADING_GAP, BLOCK_GAP)
            // In a tight list a paragraph is no paragraph, as GitHub leaves its text bare in the item; in a loose one
            // it stands 1rem below what is above it too (`li > p`).
            is Paragraph -> if (nest.tight) Margins(0f, 0f) else if (nest.inItem) Margins(BLOCK_GAP, BLOCK_GAP) else Margins(0f, BLOCK_GAP)
            // A list in an item keeps nothing above or below it (`ul ul`, `ol ul`, ...).
            is ListBlock -> throughChildren(node, Margins(0f, if (nest.inItem) 0f else BLOCK_GAP), Nest(nest.bullets, node.isTight, true, nest.lists + 1))
            // Each item after the first stands a quarter em below the last (`li + li`).
            is ListItem -> throughChildren(node, Margins(if (node.previous != null) CssText.unit(0.25f * look.fontSize) else 0f, 0f), nest.copy(inItem = true))
            // What a quote holds keeps its margins inside it (`blockquote > :first-child`, `> :last-child`).
            is BlockQuote, is FencedCodeBlock, is IndentedCodeBlock, is TableBlock, is HtmlTable, is HtmlDetails -> Margins(0f, BLOCK_GAP)
            is ThematicBreak -> Margins(HEADING_GAP, HEADING_GAP)
            is HtmlBlock -> Margins(0f, if (NotebookOutput.isMarker(node) || !HtmlTables.shows(node.literal)) 0f else BLOCK_GAP)
            is Footnotes -> Margins(0f, BLOCK_GAP)
            else -> Margins(0f, 0f)
        }
    }

    /** [own] with the first child's top and last child's bottom collapsed through, as a box with no padding there does. */
    private fun throughChildren(node: Node, own: Margins, nest: Nest): Margins {
        val first = node.firstChild?.takeIf { it !is TaskListItemMarker } ?: node.firstChild?.next ?: return own
        var last = node.lastChild ?: return own
        while (NotebookOutput.isMarker(last)) last = last.previous ?: break
        return Margins(collapse(own.top, margins(first, nest).top), collapse(own.bottom, margins(last, nest).bottom))
    }
}

/**
 * Boxes one under another, [gaps] above each (CSS pixels, the margins between collapsed), laid out at their exact
 * heights so fractions add up as a browser's do; its own exact height told to [exact].
 */
@Composable
private fun Column(gaps: FloatArray, exact: Exact, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.then(ExactData(exact))) { measurables, constraints ->
        // Each child is told where it stands in the document before it is measured, from where this stands.
        val origin = exact.origin
        val tops = FloatArray(measurables.size)
        var y = 0f
        val placeables = measurables.mapIndexed { index, measurable ->
            y += gaps.getOrElse(index) { 0f } * density
            tops[index] = y
            val child = measurable.parentData as? Exact
            child?.origin = origin + y
            val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            y += (child?.heightOr(placeable.height) ?: placeable.height.toFloat()) * density
            placeable
        }
        exact.height = y / density
        layout(constraints.maxWidth, y.roundToInt()) {
            for ((index, placeable) in placeables.withIndex()) placeable.place(0, (origin + tops[index]).roundToInt() - origin.roundToInt())
        }
    }
}

/** Blocks one after another, the margins between them collapsed, those at the ends left to the box that holds them. */
@Composable
private fun Blocks(nodes: List<Node>, context: RenderContext, nest: Nest, exact: Exact, firstLine: Float = 0f, firstMarker: Pair<Int, Int>? = null) {
    val gaps = FloatArray(nodes.size) { index ->
        val above = if (NotebookOutput.isMarker(nodes[index])) null else seenBefore(index) { nodes.getOrNull(it) }
        if (above == null) 0f else collapse(context.margins(above, nest).bottom, context.margins(nodes[index], nest).top)
    }
    Column(gaps, exact, Modifier.fillMaxWidth()) {
        for (node in nodes) {
            val inner = remember(node) { Exact() }
            val isFirst = node === nodes.first()
            Box(Modifier.fillMaxWidth().then(ExactData(inner))) { Block(node, context, nest, inner, if (isFirst) firstLine else 0f, if (isFirst) firstMarker else null) }
        }
    }
}

@Composable
internal fun Block(node: Node, context: RenderContext, nest: Nest, exact: Exact, firstLine: Float = 0f, marker: Pair<Int, Int>? = null) {
    val look = context.look
    // Live view: rules, tables, link definitions and HTML blocks show their source while a caret is in them. Table
    // cells are edited in place.
    val live = context.live
    if (live != null && (node is ThematicBreak || node is TableBlock || node is HtmlTable || node is HtmlBlock || node is LinkReferenceDefinition)) {
        val source by remember(node, live.entry) { derivedStateOf { live.state.showsSource(node, live.entry.shift) } }
        if (source) {
            SourceBlock(node, context, exact, code = node !is ThematicBreak && node !is LinkReferenceDefinition)
            return
        }
    }
    when (node) {
        is Gap -> Inline(node, context, bodyStyle(look), exact)
        // A part not read yet stands as tall as its lines would as text.
        is Pending -> androidx.compose.foundation.layout.Spacer(Modifier.fillMaxWidth().height((node.lines * look.lineHeight).dp))
        is Heading -> Heading(node, context, exact, marker)
        is Paragraph -> Inline(node, context, bodyStyle(look), exact, firstLine = firstLine, marker = marker)
        is BulletList, is OrderedList -> ListBlock(node as ListBlock, context, nest, exact)
        is BlockQuote -> Quote(node, context, exact)
        is FencedCodeBlock -> FencedBlock(node, context, exact)
        is IndentedCodeBlock -> CodeBlock(node, node.literal, "", context, exact)
        // GitHub's: a bar a quarter em tall.
        is ThematicBreak -> {
            val tall = 0.25f * look.fontSize
            exact.height = tall
            Box(Modifier.fillMaxWidth().height(tall.dp).drawBehind { drawRect(look.rule) })
        }
        is TableBlock -> Table(node, context, exact)
        is HtmlTable -> HtmlTableView(node, context, exact)
        is HtmlDetails -> Details(node, context, exact)
        is HtmlBlock -> RawHtml(node, context, exact)
        is Footnotes -> Footnotes(node, context, exact)
        else -> Blocks(children(node), context, nest, exact)
    }
}

/**
 * HTML of no other kind: the table it holds whole, drawn; else its source, so that nothing written is hidden. Comments,
 * and tags that draw nothing, take no room, as GitHub leaves them out (those round a run's output among them).
 */
@Composable
private fun RawHtml(node: HtmlBlock, context: RenderContext, exact: Exact) {
    val shows = remember(node) { !NotebookOutput.isMarker(node) && HtmlTables.shows(node.literal) }
    if (!shows) {
        exact.height = 0f
        return
    }
    val table = remember(node) { HtmlTables.single(node) }
    if (table != null) {
        HtmlTableView(table, context, exact)
        return
    }
    val look = context.look
    val live = context.live
    // A picture written out as data is millions of characters: they show only with a caret in them.
    val short = remember(node) { DATA.replace(node.literal.trimEnd()) { it.groupValues[1] + "…" } }
    if (live != null && short == node.literal.trimEnd()) {
        SourceBlock(node, context, exact, code = true)
        return
    }
    val placed = if (live == null) Modifier else Modifier.pressed(node) { live.state.placeCaret(startOf(node), live.entry.shift) }
    TextLines(
        AnnotatedString(short), codeStyle(look), look.codeLineHeight, CssText.metrics(look.codeFamilyName, look.codeFontSize).baseline(look.codeLineHeight),
        look.families, place = exact, report = exact, modifier = Modifier.fillMaxWidth().then(placed),
    )
}

/** A data address: its kind, and its payload where that is long. */
private val DATA = Regex("(data:[\\w/+.-]*(?:;[\\w=.-]+)*,)[A-Za-z0-9+/=%]{64,}")

/**
 * A quote as GitHub sets it, a line a quarter em wide down its left, its text 1em inside that and 1em from the right; or
 * the alert it is, where its first line marks one ([AlertTitle]) and something follows. In the live view the empty line
 * a caret is on is drawn as an empty paragraph, which follows too.
 */
@Composable
private fun Quote(node: BlockQuote, context: RenderContext, exact: Exact) {
    val look = context.look
    val live = context.live
    val title = node.firstChild as? AlertTitle
    val empty by if (live == null) remember { mutableStateOf(null) } else remember(node, live.entry) { derivedStateOf { live.state.emptyLineIn(node, live.entry.shift) } }
    val blocks = remember(node, empty) {
        val blocks = children(node)
        val at = empty
        if (at == null) blocks else blocks.toMutableList().apply { add(blocks.count { (startOf(it) ?: 0) < at }, Gap(0, at, 0)) }
    }
    if (title != null && blocks.size > 1) {
        Alert(title, blocks.drop(1), context, exact)
        return
    }
    Box(
        Modifier.fillMaxWidth()
            .drawBehind { drawRect(look.quoteBorder, size = Size((0.25f * look.fontSize).dp.toPx(), size.height)) }
            .padding(start = (1.25f * look.fontSize).dp, end = look.fontSize.dp),
    ) { Blocks(blocks, context, Nest(), exact) }
}

/**
 * An alert as GitHub sets it (`.markdown-alert`): a line a quarter em wide down its left in its colour, [ALERT_Y] px
 * above and below what it holds and 1rem either side, its title over [body].
 */
@Composable
private fun Alert(title: AlertTitle, body: List<Node>, context: RenderContext, exact: Exact) {
    val look = context.look
    val line = 0.25f * look.fontSize
    val gaps = FloatArray(body.size + 1) { index ->
        if (index == 0) 0f else collapse(context.margins(if (index == 1) title else body[index - 2], Nest()).bottom, context.margins(body[index - 1], Nest()).top)
    }
    Box(Modifier.fillMaxWidth().drawBehind { drawRect(look.alert(title.kind).line, size = Size(line.dp.toPx(), size.height)) }) {
        Padded(exact, ALERT_X + line, ALERT_X, ALERT_Y) { inner ->
            Column(gaps, inner, Modifier.fillMaxWidth()) {
                val titleExact = remember(title) { Exact() }
                Box(Modifier.fillMaxWidth().then(ExactData(titleExact))) { AlertTitle(title, context, titleExact) }
                for (node in body) key(node) {
                    val nodeExact = remember { Exact() }
                    Box(Modifier.fillMaxWidth().then(ExactData(nodeExact))) { Block(node, context, Nest(), nodeExact) }
                }
            }
        }
    }
}

/**
 * An alert's icon and title on a line as tall as its text (`line-height: 1`), the title 8 px after the icon. In the
 * live view its marker stands in the title's place while a caret is in it.
 */
@Composable
private fun AlertTitle(node: AlertTitle, context: RenderContext, exact: Exact) {
    val look = context.look
    val live = context.live
    val size = look.fontSize
    val colour = look.alert(node.kind).title
    val source by if (live == null) remember { mutableStateOf(false) } else remember(node, live.entry) { derivedStateOf { node in live.state.revealedIn(node, live.entry.shift) } }
    val leaf = live?.let { remember(node) { Leaf(it, node) } }
    val text = remember(node, source, look) {
        val from = startOf(node)
        val to = endOf(node)
        val map = SourceMap()
        val shown = if (source && live != null && from != null && to != null) {
            map.add(0, to - from, from, to - from)
            buildAnnotatedString { withStyle(SpanStyle(color = live.state.markupColour)) { append(live.source.subSequence(from, to)) } }
        } else {
            if (from != null && to != null) map.add(0, node.kind.title.length, from, to - from)
            AnnotatedString(node.kind.title)
        }
        leaf?.map = map
        shown
    }
    if (leaf != null) LiveLeafEffect(leaf)
    val style = bodyStyle(look).copy(color = colour, fontWeight = FontWeight.Medium, lineHeight = size.sp, lineHeightStyle = CssText.lineHeightStyle(look.bodyFamilyName, size, size))
    Box(
        Modifier.fillMaxWidth().drawBehind {
            val unit = 1.dp.toPx()
            scale(unit, unit, pivot = Offset.Zero) { drawPath(node.kind.icon, colour) }
        }.padding(start = ALERT_ICON.dp),
    ) {
        TextLines(
            text, style, size, CssText.metrics(look.bodyFamilyName, size).baseline(size), look.families, place = exact, report = exact,
            modifier = Modifier.fillMaxWidth(), leaf = leaf, overhangs = true,
        )
    }
}

/**
 * A collapsible section as GitHub sets it: its summary after a triangle, then, where it is open, what it holds, the
 * margins between them collapsed and none under the summary. A click on the summary opens and closes it: in the live
 * view one on the triangle, a click on the text placing the caret there. A caret in one of its tags shows that tag's source,
 * and one on an empty line in it has that line, as an empty paragraph.
 */
@Composable
private fun Details(node: HtmlDetails, context: RenderContext, exact: Exact) {
    val live = context.live
    val open by remember(node, context) { derivedStateOf { context.isOpen(node) } }
    val empty by if (live == null) remember { mutableStateOf(null) } else remember(node, live.entry) { derivedStateOf { live.state.emptyLineIn(node, live.entry.shift) } }
    val tail = node.lastChild as? DetailsTail
    val tags by if (live == null) remember { mutableStateOf(false to false) } else remember(node, live.entry) {
        derivedStateOf { live.state.inTags(node.head, live.entry.shift) to (tail != null && live.state.inTags(tail, live.entry.shift)) }
    }
    val body = remember(node, open, empty) {
        val at = empty
        if (!open) emptyList() else if (at == null) node.body else node.body.toMutableList().apply { add(count { (startOf(it) ?: 0) < at }, Gap(0, at, 0)) }
    }
    val gaps = FloatArray(body.size + 2) { index ->
        when (index) {
            0 -> 0f
            1 -> if (body.isEmpty()) 0f else context.margins(body[0], Nest()).top
            body.size + 1 -> context.margins(body.last(), Nest()).bottom
            else -> collapse(context.margins(body[index - 2], Nest()).bottom, context.margins(body[index - 1], Nest()).top)
        }
    }
    Column(gaps, exact, Modifier.fillMaxWidth()) {
        val headExact = remember(node) { Exact() }
        Box(Modifier.fillMaxWidth().then(ExactData(headExact))) {
            if (tags.first) SourceBlock(node.head, context, headExact, code = true) else Summary(node, open, context, headExact)
        }
        for (block in body) key(block) {
            val blockExact = remember { Exact() }
            Box(Modifier.fillMaxWidth().then(ExactData(blockExact))) { Block(block, context, Nest(), blockExact) }
        }
        if (tags.second && tail != null) {
            val tailExact = remember(node) { Exact() }
            Box(Modifier.fillMaxWidth().then(ExactData(tailExact))) { SourceBlock(tail, context, tailExact, code = true) }
        }
    }
}

/**
 * A section's summary: a triangle, [DISCLOSURE] of the text's size and [DISCLOSURE_GAP] after it, on its first line, as
 * Chromium draws one. A heading stands on lines of its own below that, its margins its own (`display: inline-block`).
 */
@Composable
private fun Summary(node: HtmlDetails, open: Boolean, context: RenderContext, exact: Exact) {
    val look = context.look
    val live = context.live
    val blocks = remember(node) { children(node.head) }
    val indent = CssText.unit(DISCLOSURE * look.fontSize) + CssText.unit(DISCLOSURE_GAP * look.fontSize)
    val clicks = if (live != null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true).pointerInput(node, context) {
        awaitPointerEventScope {
            var pressed: Offset? = null
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull() ?: continue
                when (event.type) {
                    // A link's own click is the link's, and a drag selects.
                    PointerEventType.Press -> pressed = if (change.isConsumed || event.buttons.isSecondaryPressed) null else change.position
                    PointerEventType.Release -> {
                        val from = pressed
                        pressed = null
                        if (from != null && (change.position - from).getDistance() < viewConfiguration.touchSlop) context.toggle(node)
                    }
                }
            }
        }
    }
    Box(Modifier.fillMaxWidth().then(clicks)) {
        val first = blocks.firstOrNull()
        val textFirst = first == null || first is Paragraph
        Column(FloatArray(blocks.size * 2 + 1), exact, Modifier.fillMaxWidth()) {
            if (first == null) {
                val label = remember { Exact() }
                val placed = if (live == null) Modifier else Modifier.pressed(node) { live.state.placeCaret(endOf(node.head), live.entry.shift) }
                Box(Modifier.fillMaxWidth().then(ExactData(label)).then(placed)) {
                    TextLines(
                        AnnotatedString(NO_SUMMARY), bodyStyle(look), look.lineHeight, CssText.metrics(look.bodyFamilyName, look.fontSize).baseline(look.lineHeight),
                        look.families, place = label, report = label, modifier = Modifier.fillMaxWidth(), firstLine = indent,
                    )
                }
            } else if (!textFirst) {
                val line = remember { Exact() }
                line.height = look.lineHeight
                Box(Modifier.fillMaxWidth().height(look.lineHeight.dp).then(ExactData(line)))
            }
            for (block in blocks) key(block) {
                val inner = remember { Exact() }
                if (block is Heading) Padded(inner, 0f, 0f, HEADING_GAP, BLOCK_GAP) { Heading(block, context, it, ruled = false) }
                else Box(Modifier.fillMaxWidth().then(ExactData(inner))) { Block(block, context, Nest(tight = true), inner, if (block === first) indent else 0f) }
            }
        }
        val triangle = if (live == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).pressed(node) { context.toggle(node) }
        Box(Modifier.width(indent.dp).height(look.lineHeight.dp).then(triangle).drawBehind {
            val side = CssText.unit(DISCLOSURE * look.fontSize).dp.toPx()
            val metrics = CssText.metrics(look.bodyFamilyName, look.fontSize)
            val top = (metrics.baseline(look.lineHeight)).dp.toPx() - side
            val corners = if (open) listOf(0f to 0.07f, 0.5f to 0.93f, 1f to 0.07f) else listOf(0f to 0f, 0.86f to 0.5f, 0f to 1f)
            val path = Path()
            for ((index, corner) in corners.withIndex()) {
                val (x, y) = corner
                if (index == 0) path.moveTo(x * side, top + y * side) else path.lineTo(x * side, top + y * side)
            }
            path.close()
            drawPath(path, look.foreground)
        })
    }
}

/** Calls [action] for a press here, which goes no further. */
internal fun Modifier.pressed(key: Any, action: () -> Unit): Modifier = pointerInput(key, action) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type == PointerEventType.Press && event.buttons.isPrimaryPressed) {
                event.changes.forEach { it.consume() }
                action()
            }
        }
    }
}

/** Chromium's triangle beside a summary: its side and the room after it, of the text's size; and a section's name where it has none. */
private const val DISCLOSURE = 0.66f
private const val DISCLOSURE_GAP = 0.4f
private const val NO_SUMMARY = "Details"

/** An alert's padding (`0.5rem 1rem`), and the room its icon takes: 16 px, and 8 px after it. */
private const val ALERT_X = 16f
private const val ALERT_Y = 8f
private const val ALERT_ICON = 24f

internal fun bodyStyle(look: MarkdownLook) = TextStyle(
    color = look.foreground,
    fontFamily = look.body,
    fontSize = look.fontSize.sp,
    lineHeight = look.lineHeight.sp,
    lineHeightStyle = CssText.lineHeightStyle(look.bodyFamilyName, look.fontSize, look.lineHeight),
)

/** Code as a block sets it: 85% of the text, on lines of 1.45. */
private fun codeStyle(look: MarkdownLook) = TextStyle(
    color = look.foreground,
    fontFamily = look.code,
    fontSize = look.codeFontSize.sp,
    lineHeight = look.codeLineHeight.sp,
    lineHeightStyle = CssText.lineHeightStyle(look.codeFamilyName, look.codeFontSize, look.codeLineHeight),
)

@Composable
private fun Heading(node: Heading, context: RenderContext, exact: Exact, marker: Pair<Int, Int>? = null, ruled: Boolean = true) {
    val look = context.look
    val scale = floatArrayOf(2f, 1.5f, 1.25f, 1f, 0.875f, 0.85f)[node.level - 1]
    val size = look.fontSize * scale
    val style = bodyStyle(look).copy(
        fontSize = size.sp,
        lineHeight = (CssText.unit(1.25f * size)).sp,
        fontWeight = FontWeight.SemiBold,
        lineHeightStyle = CssText.lineHeightStyle(look.bodyFamilyName, size, CssText.unit(1.25f * size)),
    )
    if (node.level <= 2 && ruled) {
        // Under the first two, a line, 0.3em below the text.
        val below = CssText.unit(0.3f * size)
        Box(Modifier.fillMaxWidth().drawBehind { drawRect(look.rule, Offset(0f, this.size.height - 1.dp.toPx()), Size(this.size.width, 1.dp.toPx())) }.padding(bottom = (below + 1f).dp)) {
            Inline(node, context, style, exact, lineHeight = CssText.unit(1.25f * size), extra = below + 1f, marker = marker)
        }
    } else {
        Inline(node, context, style, exact, lineHeight = CssText.unit(1.25f * size), marker = marker)
    }
}

/** Source offset range of [item]'s list marker (`- `, `1. `, `- [ ] `) before [first], or the whole empty item. */
private fun listMarkerRange(item: ListItem, first: Node?, source: CharSequence): Pair<Int, Int>? {
    val from = startOf(item) ?: return null
    val to = if (first == null) endOf(item) ?: from else itemContentStart(item, first, source) ?: return null
    return if (to > from) from to to else null
}

/** Where the text of [item], whose first block is [first], starts in [source]: after its marker and a task's `[ ] `. */
internal fun itemContentStart(item: ListItem, first: Node, source: CharSequence): Int? {
    var at = (if (first is Paragraph) startOf(first.firstChild) else null) ?: startOf(first) ?: return null
    if (item.firstChild is TaskListItemMarker) {
        // The box is in the first text's source, not in its literal.
        at = minOf(at + 3, source.length)
        while (at < source.length && (source[at] == ' ' || source[at] == '\t')) at++
    }
    return at
}

@Composable
private fun ListBlock(list: ListBlock, context: RenderContext, nest: Nest, exact: Exact) {
    val items = children(list)
    val bullets = if (list is BulletList) nest.bullets + 1 else nest.bullets
    val inner = Nest(bullets, list.isTight, true, nest.lists + 1)
    val start = (list as? OrderedList)?.markerStartNumber ?: 1
    val look = context.look
    val live = context.live
    // GitHub's: items 2em in, their markers outside.
    val indent = 2f * look.fontSize
    val gaps = FloatArray(items.size) { index -> if (index == 0) 0f else collapse(context.margins(items[index - 1], inner).bottom, context.margins(items[index], inner).top) }
    Column(gaps, exact, Modifier.fillMaxWidth()) {
        for ((index, item) in items.withIndex()) {
            val listItem = item as? ListItem
            // A task's box stands where the bullet would, as GitHub draws it.
            val task = item.firstChild as? TaskListItemMarker
            val content = children(item).filter { it !is TaskListItemMarker }
            val firstBlock = content.firstOrNull()
            val showMarker by if (live == null || listItem == null) {
                remember { mutableStateOf(false) }
            } else {
                remember(listItem, live.entry) { derivedStateOf { live.state.markerRevealed(listItem, live.entry.shift) } }
            }
            val inlineMarker = showMarker && (firstBlock == null || firstBlock is Paragraph || firstBlock is Heading)
            val shownMarker = if (showMarker && listItem != null) listMarkerRange(listItem, firstBlock, live!!.source) else null
            val markerRange = shownMarker.takeIf { inlineMarker }
            val itemExact = remember(item) { Exact() }
            val clickMarker = if (live == null || listItem == null) {
                Modifier
            } else {
                Modifier
                    .pointerHoverIcon(PointerIcon.Text)
                    .pointerInput(listItem, live.entry) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type == PointerEventType.Press) {
                                    event.changes.forEach { it.consume() }
                                    val at = (startOf(listItem) ?: continue) + live.entry.shift
                                    live.state.editor.selectOne(live.state.editor.buffer.placeOf(at.coerceIn(0, live.state.text.length)))
                                    live.state.requestFocus?.invoke()
                                }
                            }
                        }
                    }
            }
            Box(Modifier.fillMaxWidth().then(ExactData(itemExact))) {
                // The marker stands outside the item's box, ending a space before it, as a browser draws it.
                // When the caret is inside the marker in live mode, it is revealed inline as editable text instead.
                if (!inlineMarker) {
                    when {
                        // An item that starts with a list, a quote or code has no text line of its own to show it in:
                        // it is edited where it stands.
                        shownMarker != null && listItem != null -> MarkerSource(listItem, shownMarker, context, indent)
                        task != null -> TaskBox(task.isChecked, look, indent, live?.let { l -> { l.state.toggleTask(item, l.entry.shift) } })
                        list is OrderedList -> Number(ordinal(start + index, inner.lists) + ".", look, indent, itemExact, clickMarker)
                        else -> Box(Modifier.width(indent.dp).height(look.lineHeight.dp).then(clickMarker), contentAlignment = Alignment.CenterEnd) { Bullet(bullets, look.foreground) }
                    }
                }
                // A task's first line follows its box as GitHub's inline checkbox has it: 1.4em back, the box's 13 px,
                // 0.2em, then a space; the lines after it stand at the item's indent.
                val firstLine = if (task == null || inlineMarker) 0f else -1.4f * look.fontSize + 13f + 0.2f * look.fontSize + CssText.metrics(look.bodyFamilyName, look.fontSize).space
                Box(Modifier.padding(start = indent.dp)) {
                    if (content.isEmpty()) {
                        if (live != null) {
                            Inline(item, context, bodyStyle(look), itemExact, marker = markerRange)
                        } else {
                            itemExact.height = look.lineHeight
                            androidx.compose.foundation.layout.Spacer(Modifier.fillMaxWidth().height(look.lineHeight.dp))
                        }
                    } else {
                        Blocks(content, context, inner, itemExact, firstLine, firstMarker = markerRange)
                    }
                }
            }
        }
    }
}

/**
 * An ordered item's number as GitHub numbers a list [depth] lists deep: 1, 2, 3; in a list in a list i, ii, iii
 * (`ol ol`, `ul ol`); deeper a, b, c.
 */
internal fun ordinal(number: Int, depth: Int): String = when {
    depth <= 1 || number < 1 -> number.toString()
    depth == 2 -> roman(number)
    else -> alphabetic(number)
}

/** [number] in lower-case Roman numerals, as CSS's lower-roman writes up to 3999 (decimal past it). */
private fun roman(number: Int): String {
    if (number > 3999) return number.toString()
    val values = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
    val numerals = arrayOf("m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i")
    var rest = number
    return buildString {
        for (i in values.indices) while (rest >= values[i]) {
            append(numerals[i])
            rest -= values[i]
        }
    }
}

/** [number] as CSS's lower-alpha writes it: a to z, then aa, ab. */
private fun alphabetic(number: Int): String {
    var rest = number
    return buildString {
        while (rest > 0) {
            rest--
            insert(0, 'a' + rest % 26)
            rest /= 26
        }
    }
}

/** [item]'s marker as editable text (its source, [range]) in the marker's own place, ending where a drawn one ends. */
@Composable
private fun MarkerSource(item: ListItem, range: Pair<Int, Int>, context: RenderContext, indent: Float) {
    val look = context.look
    val space = CssText.metrics(look.bodyFamilyName, look.fontSize).space
    // The space after it stands past its end, as a drawn marker's does; a long number reaches out to the left.
    val exact = remember(item) { Exact() }
    Box(
        Modifier.layout { measurable, _ ->
            val width = (MARKER_ROOM * indent).dp.roundToPx()
            val placed = measurable.measure(Constraints.fixedWidth(width))
            val column = indent.dp.roundToPx()
            layout(column, placed.height) { placed.place(column - space.dp.roundToPx() - width, 0) }
        },
    ) {
        Inline(item, context, bodyStyle(look).copy(textAlign = TextAlign.End), exact, marker = range)
    }
}

/** The room a shown marker has, in indents. */
private const val MARKER_ROOM = 4f

/** An ordered item's number in a column [indent] wide, ending a space before its text, on its first line as the item's text is set. */
@Composable
private fun Number(number: String, look: MarkdownLook, indent: Float, item: Exact, modifier: Modifier = Modifier) {
    Box(Modifier.width(indent.dp).padding(end = CssText.metrics(look.bodyFamilyName, look.fontSize).space.dp).then(modifier)) {
        TextLines(
            // Figures of one width, as the browser's own markers have them (`::marker { font-variant-numeric: tabular-nums }`).
            AnnotatedString(number), bodyStyle(look).copy(textAlign = TextAlign.End, fontFeatureSettings = "tnum"), look.lineHeight,
            CssText.metrics(look.bodyFamilyName, look.fontSize).baseline(look.lineHeight), look.families, place = item, report = null,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A task's checkbox, the design's, placed as GitHub places its own in an item [indent] in: 1.4em left of the text
 * (`margin-left: -1.4em`), its middle half the text's x-height over the baseline with a quarter em below it
 * (`vertical-align: middle`, `margin-bottom: .25em`). In the live view a click calls [onToggle].
 */
@Composable
private fun TaskBox(checked: Boolean, look: MarkdownLook, indent: Float, onToggle: (() -> Unit)? = null) {
    val metrics = CssText.metrics(look.bodyFamilyName, look.fontSize)
    val top = metrics.baseline(look.lineHeight) - metrics.xHeight / 2f - (TASK_BOX + 0.25f * look.fontSize) / 2f
    val left = indent - 1.4f * look.fontSize
    // Pressed by the mouse alone: the keys stay the text's (inside DittoParts, whose theme adds its own focusTarget).
    Box(Modifier.offset(left.dp, top.dp).width(TASK_BOX.dp).height(TASK_BOX.dp)) {
        DittoParts { Checkbox(checked, { onToggle?.invoke() }, "Task box".loc, Modifier.focusProperties { canFocus = false }.pointerHoverIcon(PointerIcon.Default)) }
        // Read, not edited: nothing to press, and nothing dimmed.
        if (onToggle == null) Box(Modifier.matchParentSize().pointerInput(Unit) { })
    }
}

/** A [Checkbox]'s side. */
private const val TASK_BOX = 16f

/** A rounded box's outline, a pixel wide, inside its bounds as a CSS border is. */
private fun DrawScope.insetStroke(colour: Color, radius: CornerRadius) {
    val half = 0.5.dp.toPx()
    drawRoundRect(colour, Offset(half, half), Size(size.width - 2 * half, size.height - 2 * half), radius, style = Stroke(1.dp.toPx()))
}

/** A bulleted list's marker: a disc, then a circle, then a square, as a browser draws them deeper. */
@Composable
private fun Bullet(depth: Int, colour: Color) {
    Box(Modifier.padding(end = 12.dp).width(5.dp).height(5.dp).drawBehind {
        when (depth) {
            1 -> drawCircle(colour)
            2 -> drawCircle(colour, radius = size.minDimension / 2 - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
            else -> drawRect(colour)
        }
    })
}

@Composable
private fun CodeBlock(node: Node, literal: String, info: String, context: RenderContext, exact: Exact) {
    val look = context.look
    // Coloured like the code editor colours the fence's language, once its lexer is ready. In the live view the fences
    // are shown while a caret is in the block.
    val language = remember(info) { languageOf(info) }
    val ready = TextMateWarmup.readyCount
    val live = context.live
    val fences by if (live == null) remember { mutableStateOf(false) } else remember(node, live.entry) { derivedStateOf { node in live.state.revealedIn(node, live.entry.shift) } }
    val leaf = live?.let { remember(node) { Leaf(it, node) } }
    val coloured = remember(node, literal, language, context.theme, ready, fences) {
        val built = codeText(node, literal, language, context, fences)
        leaf?.map = built.second
        built.first
    }
    val code = coloured.text
    if (leaf != null) LiveLeafEffect(leaf)
    val style = codeStyle(look)
    // GitHub's pre: its code on its own lines, 85% of the text on lines of 1.45, 16 px in from its edges; a border the
    // theme draws stands inside those 16 px, so blocks keep GitHub's size in every theme.
    val codeBaseline = CssText.metrics(look.codeFamilyName, look.codeFontSize).baseline(look.codeLineHeight)
    val padding = CODE_PADDING
    // A line longer than the block stays inside it: the block scrolls sideways, its padding with it, as a browser's pre
    // with `overflow: auto` does (GitHub's and VS Code's), and shows a scrollbar while it can.
    val sideways = remember(node) { ScrollState(0) }
    // The text's own height, apart from the block's: a text laid out again alone, its colours changed, tells it anew.
    val textHeight = remember { Exact() }
    if (leaf != null) CaretInSight(leaf, sideways, padding * LocalDensity.current.density)
    val corner = remember { Corner() }
    val clip = literal.removeSuffix("\n")
    val clipboard = live?.state?.editor?.clipboard ?: ditto.ide.code.CodeClipboard.SYSTEM
    val notebook = context.page.notebook
    Box(
        Modifier.fillMaxWidth()
            // At least as tall as its copy button needs (GitHub's `pre:has(+ .zeroclipboard-container)`).
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                exact.height = max(textHeight.heightOr(placeable.height), CODE_LEAST)
                val height = max(placeable.height, CODE_LEAST.dp.roundToPx())
                layout(placeable.width, height) { placeable.place(0, 0) }
            }
            .drawBehind {
                drawRoundRect(look.codeBlockBackground, cornerRadius = CornerRadius(ROUNDING.dp.toPx()))
                look.codeBlockBorder?.let { insetStroke(it, CornerRadius(ROUNDING.dp.toPx())) }
            }
            // The one hearing of the pointer the copy button needs, over the whole block, so it tells of the block too.
            .then(CornerHearing(corner, clip, clipboard, button = true, runs = if (notebook != null) info else null)),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(ROUNDING.dp))
                .horizontalScroll(sideways)
                .padding(padding.dp),
        ) {
            TextLines(
                coloured, style, look.codeLineHeight, codeBaseline, look.families,
                place = exact, report = textHeight, inset = padding, extra = 2 * padding, softWrap = false,
                leaf = leaf,
            )
        }
        CopyIcon(corner, look, Modifier.align(Alignment.TopEnd))
        // What runs it, left of its copy button: while the pointer is over it or a caret in it, always once the document was run.
        if (notebook != null && (corner.over || fences || context.page.ran) && remember(info) { Notebook.runnerOf(info) != null }) {
            RunButton(notebook, remember(node, live?.entry) { offsetOf(node, live) }, Modifier.align(Alignment.TopEnd).padding(top = CORNER_INSET.dp, end = CORNER_NEXT.dp))
        }
        if (sideways.maxValue > 0) {
            LaneBar(
                rememberScrollbarAdapter(sideways), Orientation.Horizontal, context.page.theme.palette,
                // Clear of the block's rounded corners.
                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = (ROUNDING / 2).dp, end = (ROUNDING / 2).dp),
            )
        }
    }
}

/**
 * Keeps the caret of [leaf], a code block's text, inside the block as it moves along a line longer than the block:
 * [sideways] scrolls just enough to bring it [margin] pixels inside the block's edge, as an editor scrolls to its caret.
 */
@Composable
private fun CaretInSight(leaf: Leaf, sideways: ScrollState, margin: Float) {
    val editor = leaf.block.state.editor
    LaunchedEffect(leaf, sideways) {
        androidx.compose.runtime.snapshotFlow { editor.primary.caret to editor.revision }.collect { (caret, _) ->
            androidx.compose.runtime.withFrameNanos { }
            val offset = editor.buffer.offsetOf(caret)
            if (leaf.block.state.ownerOf(offset) !== leaf || !leaf.attached) return@collect
            val x = margin + leaf.hits.caret(leaf.toDisplay(offset).coerceIn(0, leaf.length), 1f).left
            val view = sideways.viewportSize.toFloat()
            val target = when {
                x - margin < sideways.value -> x - margin
                x + margin > sideways.value + view -> x + margin - view
                else -> return@collect
            }
            sideways.scrollTo(target.toInt().coerceIn(0, sideways.maxValue))
        }
    }
}

/** The pixels a CSS pixel is, as [result] was laid out at. */
private fun density(result: TextLayoutResult): Float = result.layoutInput.density.density

/** The language a fence names, the first word of its info string. */
private val FencedCodeBlock.language: String get() = info.trim().substringBefore(' ')

/** How the blocks of the language [info] names show, where its module shows them as something other than code; null where as code. */
private fun blockView(info: String): CodeBlockView? = languageOf(info)?.let { language -> LanguageModule.of(language)?.block(language) }

/** What the fences of [text] show in [theme] other than code, read ahead ([CodeBlockView.prepare]), before the text itself shows. */
internal fun readBlocksAhead(text: String, theme: CodeTheme) {
    if (text.length > LONGEST_AHEAD || FENCE.findAll(text).none { blockView(it.groupValues[1]) != null }) return
    val codes = LinkedHashMap<CodeBlockView, ArrayList<String>>()
    fun visit(node: Node) {
        if (node is FencedCodeBlock) blockView(node.language)?.let { codes.getOrPut(it) { ArrayList() } += node.literal }
        children(node).forEach(::visit)
    }
    visit(Markdown.parse(text))
    for ((view, blocks) in codes) view.prepare(blocks, theme)
}

/** A fence's opening line, with the language it names; and the longest text whose fences are looked for as it opens. */
private val FENCE = Regex("(?:```|~~~)[ \\t]*([^\\s`]+)")
internal const val LONGEST_AHEAD = 1 shl 20

/**
 * A fenced block: its code, or what its language's module shows instead (a diagram), with the copy button GitHub gives
 * both. In the live view a caret in it shows the code, and a click on what it shows puts one there.
 */
@Composable
private fun FencedBlock(node: FencedCodeBlock, context: RenderContext, exact: Exact) {
    val info = node.language
    val view = remember(info) { blockView(info) }
    val live = context.live
    val source by if (view == null || live == null) remember { mutableStateOf(false) } else remember(node, live.entry) { derivedStateOf { live.state.showsSource(node, live.entry.shift) } }
    if (view == null || source) {
        CodeBlock(node, node.literal, info, context, exact)
        return
    }
    val leaf = live?.let {
        remember(node) {
            Leaf(it, node).apply {
                // All of its code, as one letter as tall as what it shows: arrows and clicks go into it.
                val code = node.sourceSpans.drop(1).let { spans -> if (node.closingFenceLength != null) spans.dropLast(1) else spans }
                if (code.isNotEmpty()) map.add(0, 1, code.first().inputIndex, code.last().let { last -> last.inputIndex + last.length } - code.first().inputIndex)
                hits.reset(1)
                hits.length = map.length
            }
        }
    }
    if (leaf != null) LiveLeafEffect(leaf)
    val edit: (() -> Unit)? = leaf?.let {
        {
            val state = it.block.state
            state.editor.selectOne(state.editor.buffer.placeOf(it.start.coerceIn(0, state.text.length)))
            state.requestFocus?.invoke()
        }
    }
    Box(
        Modifier.fillMaxWidth()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                exact.height = placeable.height / density
                leaf?.hits?.bottoms?.set(0, placeable.height.toFloat())
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .let { if (leaf == null) it else it.onPlaced { coordinates -> leaf.coordinates = coordinates }.onGloballyPositioned { coordinates -> leaf.coordinates = coordinates } }
            .drawWithContent {
                drawContent()
                if (leaf != null && leaf.selected) drawRect(leaf.block.state.theme.palette.selection.copy(alpha = 0.4f))
            },
    ) {
        view.Content(
            node.literal, context.theme, edit, context.onLink, Modifier,
            corner = { CopyButton(node.literal.removeSuffix("\n"), context.look, live?.state?.editor?.clipboard ?: ditto.ide.code.CodeClipboard.SYSTEM, it) },
        ) {
            val code = remember(node) { Exact() }
            CodeBlock(node, node.literal, info, context.withoutLive(), code)
        }
    }
}

/** Where [node]'s fence starts in the document's text, asked each time: text changed before it moves it without its block composing again. */
private fun offsetOf(node: Node, live: LiveBlock?): () -> Int = { (startOf(node) ?: 0) + (live?.entry?.shift ?: 0) }

/** The language a fence's info string names: by its id, as `kotlin`, or by its files' extension, as `kt`. */
internal fun languageOf(info: String): Language? {
    if (info.isBlank()) return null
    val name = info.lowercase()
    return Language.all.firstOrNull { it.id == name } ?: Language.forFile("x.$name").takeIf { it !== Language.PLAIN }
}

/** A code block's coloured text and, in the live view, its source map. With [fences], the fence lines are included. */
private fun codeText(node: Node, literal: String, language: Language?, context: RenderContext, fences: Boolean): Pair<AnnotatedString, SourceMap> {
    val code = literal.removeSuffix("\n")
    val coloured = CodeColours.of(code, language, context.theme)
    val map = SourceMap()
    val live = context.live ?: return coloured to map
    val source = live.source
    val spans = node.sourceSpans
    val fenced = node is FencedCodeBlock
    val opening = if (fenced) spans.firstOrNull() else null
    // The last span is the closing fence unless the block is unclosed.
    val closing = if (fenced && (node as FencedCodeBlock).closingFenceLength != null && spans.size > 1) spans.last() else null
    val content = spans.drop(if (opening != null) 1 else 0).dropLast(if (closing != null) 1 else 0)
    val lines = code.split('\n')
    val muted = SpanStyle(color = live.state.markupColour)
    val text = buildAnnotatedString {
        fun spanText(span: ditto.commonmark.node.SourceSpan) = source.subSequence(span.inputIndex, span.inputIndex + span.length)
        // Index just past the next line break in [source] from [offset], capped at [limit].
        fun afterBreak(offset: Int, limit: Int): Int {
            var i = offset.coerceAtMost(limit)
            while (i < limit && source[i] != '\n') i++
            return if (i < limit) i + 1 else limit
        }
        val sourceLimit = closing?.inputIndex ?: source.length
        val firstLine = opening?.let { it.lineIndex + 1 } ?: content.firstOrNull()?.lineIndex ?: 0
        val byLine = HashMap<Int, ditto.commonmark.node.SourceSpan>(content.size * 2)
        for (span in content) byLine[span.lineIndex] = span
        val contentStart = if (opening != null) afterBreak(opening.inputIndex + opening.length, sourceLimit) else content.firstOrNull()?.inputIndex ?: 0
        if (fences && opening != null) {
            map.add(length, opening.length, opening.inputIndex, opening.length)
            withStyle(muted) { append(spanText(opening)) }
            val next = byLine[firstLine]?.inputIndex ?: contentStart
            map.add(length, 1, opening.inputIndex + opening.length, (next - opening.inputIndex - opening.length).coerceAtLeast(0))
            append('\n')
        }
        val start = length
        append(coloured)
        var at = start
        var cursor = contentStart
        // CommonMark omits source spans for blank lines; align each content line by its document line index so blank
        // lines do not shift or drop the source map for the lines after them.
        if (literal.isNotEmpty() || content.isNotEmpty()) {
            for ((index, line) in lines.withIndex()) {
                val docLine = firstLine + index
                val span = byLine[docLine]
                val lineEnd = if (span != null) {
                    val spanEnd = span.inputIndex + span.length
                    map.addText(at, line, source, span.inputIndex, spanEnd, entities = false)
                    spanEnd
                } else if (line.isEmpty()) {
                    cursor.coerceAtMost(sourceLimit)
                } else {
                    var end = cursor.coerceAtMost(sourceLimit)
                    while (end < sourceLimit && source[end] != '\n' && source[end] != '\r') end++
                    map.addText(at, line, source, cursor.coerceAtMost(end), end, entities = false)
                    end
                }
                at += line.length
                cursor = lineEnd
                if (index + 1 < lines.size) {
                    val nextBreak = afterBreak(cursor, sourceLimit)
                    val nextSpan = byLine[docLine + 1]
                    val breakEnd = if (nextSpan != null && nextSpan.inputIndex >= nextBreak) nextSpan.inputIndex else nextBreak
                    map.add(at, 1, cursor, (breakEnd - cursor).coerceAtLeast(0))
                    cursor = breakEnd
                    at++
                }
            }
        }
        if (fences && closing != null) {
            val from = cursor.coerceAtMost(closing.inputIndex)
            map.add(length, 1, from, (closing.inputIndex - from).coerceAtLeast(0))
            append('\n')
            map.add(length, closing.length, closing.inputIndex, closing.length)
            withStyle(muted) { append(spanText(closing)) }
        }
    }
    return text to map
}

/** Where a table's lines stand, as it was last laid out: between its rows and between its columns. */
internal class TableLines {
    var rows = IntArray(0)
    var columns = IntArray(0)
}

/** GitHub's table cells' padding: 13 px either side, 6 px above and below. */
internal const val CELL_X = 13f
internal const val CELL_Y = 6f

/**
 * A table as GitHub draws one: as wide as its content, each column as wide as its widest cell, cells padded 6 by 13 px
 * and centred in their rows, a 1 px line round every cell (`border-collapse`).
 */
@Composable
private fun Table(table: TableBlock, context: RenderContext, exact: Exact) {
    val look = context.look
    val live = context.live
    // Sorted, or a page of it, in the live view alone.
    val shown = live?.let { remember(table, it.entry, it.state.tables.version) { it.state.tables.of(table, it.entry) } }
    if (shown != null) DisposableEffect(shown) {
        live.state.tables.drawn(shown)
        onDispose { live.state.tables.gone(shown) }
    }
    val (rows, columns, cells, headRows) = remember(table, look, shown?.differs, if (shown?.differs == true) shown.rows() else null) {
        val rowList = if (shown?.differs == true) children(table.firstChild!!).filterIsInstance<TableRow>().map { table.firstChild!! to it } + shown.rows().map { it.parent!! to it }
        else children(table).flatMap { section -> children(section).filterIsInstance<TableRow>().map { row -> section to row } }
        val cols = rowList.maxOfOrNull { (_, row) -> children(row).size } ?: 0
        // Figures of one width, as GitHub sets tables (`font-variant: tabular-nums`): share the 6 cell styles across the table.
        val baseBody = bodyStyle(look).copy(fontFeatureSettings = "tnum")
        val baseHead = baseBody.copy(fontWeight = FontWeight.SemiBold)
        val bodyStart = baseBody.copy(textAlign = TextAlign.Start)
        val bodyCenter = baseBody.copy(textAlign = TextAlign.Center)
        val bodyEnd = baseBody.copy(textAlign = TextAlign.End)
        val headStart = baseHead.copy(textAlign = TextAlign.Start)
        val headCenter = baseHead.copy(textAlign = TextAlign.Center)
        val headEnd = baseHead.copy(textAlign = TextAlign.End)
        val cellList = ArrayList<Pair<TableCell, TextStyle>>(rowList.size * cols)
        var headCount = 0
        for ((section, row) in rowList) {
            val isHead = section is TableHead
            if (isHead) headCount++
            var child = row.firstChild
            while (child != null) {
                if (child is TableCell) {
                    val style = when (child.alignment) {
                        TableCell.Alignment.CENTER -> if (isHead) headCenter else bodyCenter
                        TableCell.Alignment.RIGHT -> if (isHead) headEnd else bodyEnd
                        TableCell.Alignment.LEFT -> if (isHead) headStart else bodyStart
                        // A head cell the table aligns no way is centred, as a browser's th is.
                        else -> if (isHead) headCenter else bodyStart
                    }
                    cellList += child to style
                }
                child = child.next
            }
        }
        TableLayoutData(rowList, cols, cellList, headCount)
    }
    val measurer = LocalMarkdownTextMeasurer.current ?: androidx.compose.ui.text.rememberTextMeasurer()
    val builts = remember(table, look, if (shown == null) null else rows) {
        cells.map { (cell, _) -> InlineBuilder(if (cell.sourceSpans.isEmpty()) context.withoutLive() else context).build(cell) }
    }
    val pictures = pictureWidths(builts)
    val long = shown?.long == true
    if (long) Column(FloatArray(2), exact, Modifier.fillMaxWidth()) {
        val gridExact = remember { Exact() }
        Box(Modifier.fillMaxWidth().then(ExactData(gridExact))) { TableCells(table, shown, cells, builts, pictures, headRows, columns, measurer, context, gridExact) }
        val pagesExact = remember { Exact().apply { height = PAGES_HEIGHT } }
        Box(Modifier.fillMaxWidth().height(PAGES_HEIGHT.dp).then(ExactData(pagesExact))) { TablePages(shown!!, look) }
    } else TableCells(table, shown, cells, builts, pictures, headRows, columns, measurer, context, exact)
}

/** Cached structure and shared cell styles for one rendered Markdown [Table]. */
private data class TableLayoutData(
    val rows: List<Pair<Node, TableRow>>,
    val columns: Int,
    val cells: List<Pair<TableCell, TextStyle>>,
    val headRows: Int,
)

/** Cached cell width measurements for [TableCells], invalidated when cell content, pictures, density or padding change. */
private class CachedTableWidths {
    var density = Float.NaN
    var fontScale = Float.NaN
    var pad = -1
    var pictures: List<IntArray>? = null
    var result: Pair<IntArray, IntArray>? = null
}

/** The grid of [Table]: its [cells] shown, the first [headRows] rows its header's, [builts] and [pictures] what they hold. */
@Composable
private fun TableCells(
    table: TableBlock, shown: TableShown?, cells: List<Pair<TableCell, TextStyle>>, builts: List<BuiltInline>, pictures: List<IntArray>,
    headRows: Int, columns: Int, measurer: androidx.compose.ui.text.TextMeasurer, context: RenderContext, exact: Exact,
) {
    val look = context.look
    val tables = context.live?.state?.tables
    val unwrapped = remember(builts) { arrayOfNulls<TextLayoutResult>(cells.size) }
    val cachedWidths = remember(builts) { CachedTableWidths() }
    TableGrid(
        columns, exact, look, context.page.theme.palette, over = { lines -> if (tables != null) drawArrows(table, shown, tables, lines, look, measurer) }, striped = { row -> row >= headRows && (row - headRows + 1) % 2 == 0 },
        widths = { pad ->
            val kept = cachedWidths.result
            if (kept != null && cachedWidths.density == density && cachedWidths.fontScale == fontScale && cachedWidths.pad == pad && samePictures(cachedWidths.pictures, pictures)) {
                kept
            } else {
                val most = IntArray(cells.size)
                val least = IntArray(cells.size)
                for (index in cells.indices) {
                    val (width, word, layout) = inlineWidthsWithLayout(builts[index], cells[index].second, measurer, this, pictures[index])
                    unwrapped[index] = if (pictures[index].isEmpty()) layout else null
                    most[index] = width + pad
                    least[index] = word + pad
                }
                (most to least).also {
                    cachedWidths.density = density
                    cachedWidths.fontScale = fontScale
                    cachedWidths.pad = pad
                    cachedWidths.pictures = pictures
                    cachedWidths.result = it
                }
            }
        },
    ) {
        for ((index, entry) in cells.withIndex()) {
            val (cell, style) = entry
            val cellExact = remember(cell) { Exact() }
            // Synthetic cells padded by CommonMark for short rows have no source span: render without a live leaf.
            val cellContext = if (cell.sourceSpans.isEmpty()) context.withoutLive() else context
            Box(Modifier.then(ExactData(cellExact)).padding(horizontal = CELL_X.dp, vertical = CELL_Y.dp)) {
                Inline(
                    cell, cellContext, style, cellExact, extra = 2 * CELL_Y, inset = CELL_Y,
                    preBuilt = builts[index], unwrappedLayout = { unwrapped[index] },
                )
            }
        }
    }
}

/**
 * An HTML table as GitHub draws one ([HtmlTable]): set as a Markdown table is ([Table]), its cells holding blocks, a head
 * cell's text in semibold and centred; the blocks a browser puts before it above it.
 */
@Composable
private fun HtmlTableView(table: HtmlTable, context: RenderContext, exact: Exact) {
    val look = context.look
    val columns = table.rows.maxOfOrNull { it.cells.size } ?: 0
    val cells = table.rows.flatMap { row -> List(columns) { row.cells.getOrNull(it) } }
    val measurer = LocalMarkdownTextMeasurer.current ?: androidx.compose.ui.text.rememberTextMeasurer()
    val head = remember(look) { bodyStyle(look).copy(textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum") }
    val body = remember(look) { bodyStyle(look).copy(fontFeatureSettings = "tnum") }
    // The HTML's own text is no source the live view edits: only the Markdown in the cells is.
    val htmlContext = remember(context) { context.withoutLive() }
    val live = context.live
    val built = remember(table, look) {
        cells.map { cell -> cell?.blocks.orEmpty().map { block -> if (block in table.own) InlineBuilder(htmlContext).build(block) else null } }
    }
    val grid = remember { Exact() }
    val cachedWidths = remember(table, built, head, body) { CachedTableWidths() }
    val gridBlock: @Composable () -> Unit = {
        TableGrid(
            columns, grid, look, context.page.theme.palette, striped = { row -> table.rows.getOrNull(row)?.position?.rem(2) == 0 },
            widths = { pad ->
                val kept = cachedWidths.result
                if (kept != null && cachedWidths.density == density && cachedWidths.fontScale == fontScale && cachedWidths.pad == pad) {
                    kept
                } else {
                    val most = IntArray(cells.size)
                    val least = IntArray(cells.size)
                    for ((index, cell) in cells.withIndex()) {
                        val style = if (cell?.head == true) head else body
                        for ((at, block) in cell?.blocks.orEmpty().withIndex()) {
                            val (width, word) = blockWidths(block, built[index][at], style, context, measurer, this)
                            most[index] = max(most[index], width)
                            least[index] = max(least[index], word)
                        }
                        most[index] += pad
                        least[index] += pad
                    }
                    (most to least).also {
                        cachedWidths.density = density
                        cachedWidths.fontScale = fontScale
                        cachedWidths.pad = pad
                        cachedWidths.result = it
                    }
                }
            },
        ) {
            for ((index, cell) in cells.withIndex()) {
                val cellExact = remember(cell) { Exact() }
                // A click on the HTML's own words shows its source, the caret in that cell.
                val placed = if (live == null || cell == null || !cell.blocks.all { it in table.own }) Modifier
                else Modifier.pressed(cell) { live.state.placeCaret(cell.at, live.entry.shift) }
                Padded(cellExact, CELL_X, CELL_X, CELL_Y, modifier = placed) { inner ->
                    if (cell != null) {
                        val nodes = cell.blocks
                        val style = styleOf(cell, head, body)
                        val gaps = FloatArray(nodes.size) { index -> if (index == 0) 0f else collapse(context.margins(nodes[index - 1], Nest()).bottom, context.margins(nodes[index], Nest()).top) }
                        Column(gaps, inner, Modifier.fillMaxWidth()) {
                            for ((at, node) in nodes.withIndex()) {
                                val nodeExact = remember(node) { Exact() }
                                Box(Modifier.fillMaxWidth().then(ExactData(nodeExact))) {
                                    if (built[index][at] != null) Inline(node, htmlContext, style, nodeExact)
                                    else Block(node, context, Nest(), nodeExact)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (table.before.isEmpty()) {
        // The grid is the block: it tells the table's exact height.
        TableGridHolder(exact, grid) { gridBlock() }
        return
    }
    val gaps = remember(table, context) {
        val before = table.before
        FloatArray(before.size + 1) { index ->
            if (index == 0) 0f else collapse(context.margins(before[index - 1], Nest()).bottom, 0f)
        }
    }
    Column(gaps, exact, Modifier.fillMaxWidth()) {
        for (node in table.before) {
            val nodeExact = remember(node) { Exact() }
            Box(Modifier.fillMaxWidth().then(ExactData(nodeExact))) { Block(node, context, Nest(), nodeExact) }
        }
        Box(Modifier.fillMaxWidth().then(ExactData(grid))) { gridBlock() }
    }
}

/** [cell]'s text: a head cell's semibold and centred, either on the side its `align` names. */
private fun styleOf(cell: HtmlCell, head: TextStyle, body: TextStyle): TextStyle {
    val style = if (cell.head) head else body
    return when (cell.align) {
        "left" -> style.copy(textAlign = TextAlign.Left)
        "center" -> style.copy(textAlign = TextAlign.Center)
        "right" -> style.copy(textAlign = TextAlign.Right)
        else -> style
    }
}

/** [content], a table's grid laid out into [grid], as the block [exact] is: the same height, the same place. */
@Composable
private fun TableGridHolder(exact: Exact, grid: Exact, content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        grid.origin = exact.origin
        val placeable = measurables.single().measure(constraints)
        exact.height = grid.heightOr(placeable.height)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

/** Blocks inside padding of [start], [end], [y] above and [below] CSS pixels; their exact height, padding with it, told to [exact]. */
@Composable
private fun Padded(exact: Exact, start: Float, end: Float, y: Float, below: Float = y, modifier: Modifier = Modifier, content: @Composable (Exact) -> Unit) {
    val inner = remember { Exact() }
    Layout({ Box { content(inner) } }, modifier.then(ExactData(exact))) { measurables, constraints ->
        val left = start.dp.roundToPx()
        val top = y * density
        inner.origin = exact.origin + top
        val placeable = measurables.single().measure(Constraints(maxWidth = (constraints.maxWidth - left - end.dp.roundToPx()).coerceAtLeast(0), maxHeight = Constraints.Infinity))
        exact.height = inner.heightOr(placeable.height) + y + below
        val height = (exact.height * density).roundToInt()
        layout(constraints.maxWidth, height) { placeable.place(left, ((exact.origin + top).roundToInt() - exact.origin.roundToInt())) }
    }
}

/** The widths of what each picture of [builts]' cells takes once read (CSS pixels; 0 until read). */
@Composable
private fun pictureWidths(builts: List<BuiltInline>): List<IntArray> = builts.mapIndexed { index, built ->
    val widths = built.images.entries.map { (id, image) ->
        key(index, id) { produceState(Pictures.kept(image), image.path, image.url, Pictures.changes) { value = Pictures.read(image) } }
    }
    IntArray(widths.size) { widths[it].value?.first?.width ?: 0 }
}

/**
 * How wide [built], set in [style], is on one line, and its longest run between the spaces a line may end at (not
 * code's or keys' padding), in pixels: a picture at its own width on the one line, and none in the run, as a browser
 * sizes a picture of `max-width: 100%` in a table.
 */
private fun inlineWidths(built: BuiltInline, style: TextStyle, measurer: androidx.compose.ui.text.TextMeasurer, density: Density, pictures: IntArray = IntArray(0)): Pair<Int, Int> {
    val (width, word, _) = inlineWidthsWithLayout(built, style, measurer, density, pictures)
    return width to word
}

private fun samePictures(a: List<IntArray>?, b: List<IntArray>): Boolean {
    if (a == null || a.size != b.size) return false
    for (i in a.indices) if (!a[i].contentEquals(b[i])) return false
    return true
}

private fun isPaddingEdge(boxes: List<Triple<Int, Int, BoxKind>>, at: Int): Boolean {
    for (i in boxes.indices) {
        val box = boxes[i]
        if (at == box.first || at == box.second - 1) return true
    }
    return false
}

private fun inlineWidthsWithLayout(built: BuiltInline, style: TextStyle, measurer: androidx.compose.ui.text.TextMeasurer, density: Density, pictures: IntArray = IntArray(0)): Triple<Int, Int, TextLayoutResult> {
    val text = built.text
    // The padding round inline code and keys takes its own room, not a space's, as it is drawn.
    val paddings = if (!built.hasInline) emptyList() else text.getStringAnnotations(INLINE_CONTENT_TAG, 0, text.length).mapNotNull { range ->
        paddingPlaceholder(range.item, density)?.let { AnnotatedString.Range(it, range.start, range.end) }
    }
    val lineStyle = style.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, textAlign = TextAlign.Unspecified)
    val layout = measurer.measure(text, lineStyle, placeholders = paddings, softWrap = false, density = density)
    var picSum = 0
    for (p in pictures) picSum += p
    val width = layout.size.width + if (picSum == 0) 0 else with(density) { picSum.dp.roundToPx() }
    val boxes = built.boxes
    val raw = text.text
    var word = 0
    var from = 0
    for (at in 0..raw.length) {
        if (at < raw.length && (!raw[at].isWhitespace() || (boxes.isNotEmpty() && isPaddingEdge(boxes, at)))) continue
        if (at > from) word = max(word, ceil(layout.getHorizontalPosition(at, usePrimaryDirection = true) - layout.getHorizontalPosition(from, usePrimaryDirection = true)).toInt())
        from = at + 1
    }
    return Triple(width, word, layout)
}

/**
 * How wide [block] is at most and at least, in pixels: a code block its longest line and its padding (it never wraps),
 * text as [inlineWidths] gives, anything else as the widest of what it holds.
 */
private fun blockWidths(block: Node, built: BuiltInline?, style: TextStyle, context: RenderContext, measurer: androidx.compose.ui.text.TextMeasurer, density: Density): Pair<Int, Int> {
    if (built != null) return inlineWidths(built, style, measurer, density)
    val literal = (block as? FencedCodeBlock)?.literal ?: (block as? IndentedCodeBlock)?.literal
    if (literal != null) {
        val line = measurer.measure(literal.removeSuffix("\n"), codeStyle(context.look).copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified), softWrap = false, density = density).size.width
        val width = line + with(density) { (2 * CODE_PADDING).dp.roundToPx() }
        return width to width
    }
    if (block is Paragraph || block is Heading) return inlineWidths(InlineBuilder(context.withoutLive()).build(block), style, measurer, density)
    var most = 0
    var least = 0
    for (child in children(block)) {
        val (m, l) = blockWidths(child, null, style, context, measurer, density)
        most = max(most, m)
        least = max(least, l)
    }
    return most to least
}

/**
 * A grid of cells [columns] to a row, as GitHub's `table` sets it (`display: block; width: max-content; max-width:
 * 100%; overflow: auto`): each column as wide as its widest cell ([widths] gives each cell's widest and narrowest,
 * padding [pad] included) where the table fits; where not, each column as narrow as its narrowest cell and given the
 * rest of the room as far as it would grow (a browser's automatic table layout); where even that does not fit, as
 * narrow as it goes, the table scrolling sideways with a scrollbar while it can. A line stands round every cell, and the
 * rows [striped] tells, GitHub's `tr:nth-child(2n)`, stand on the code blocks' colour, GitHub's muted background.
 */
@Composable
private fun TableGrid(columns: Int, exact: Exact, look: MarkdownLook, palette: EditorPalette, over: DrawScope.(TableLines) -> Unit = {}, striped: (row: Int) -> Boolean, widths: androidx.compose.ui.layout.MeasureScope.(pad: Int) -> Pair<IntArray, IntArray>, content: @Composable () -> Unit) {
    val drawn = remember { TableLines() }
    val sideways = rememberScrollState()
    val room = remember { IntArray(1) }
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    room[0] = constraints.maxWidth
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .horizontalScroll(sideways),
        ) {
            Layout(
                content = content,
                modifier = Modifier.drawBehind {
                    val one = 1.dp.toPx()
                    for (r in 0 until drawn.rows.size - 1) if (striped(r)) drawRect(look.codeBlockBackground, Offset(0f, drawn.rows[r].toFloat()), Size(size.width, (drawn.rows[r + 1] - drawn.rows[r]).toFloat()))
                    for (y in drawn.rows) drawRect(look.rule, Offset(0f, y.toFloat()), Size(size.width, one))
                    for (x in drawn.columns) drawRect(look.rule, Offset(x.toFloat(), 0f), Size(one, size.height))
                    over(drawn)
                },
            ) { measurables, _ ->
                val line = 1.dp.toPx()
                val lineWidth = line.roundToInt()
                // Each side rounded to pixels on its own, as the cells' padding is: at 150%, 13 px a side is 2 * 20 px, not 39.
                val (cellMost, cellLeast) = widths(2 * CELL_X.dp.roundToPx())
                val most = IntArray(columns)
                val least = IntArray(columns)
                for (index in cellMost.indices) {
                    most[index % columns] = max(most[index % columns], cellMost[index])
                    least[index % columns] = max(least[index % columns], cellLeast[index])
                }
                val space = room[0] - (columns + 1) * lineWidth
                val widthsOf = when {
                    most.sum() <= space -> most
                    least.sum() >= space -> least
                    else -> {
                        val spare = space - least.sum()
                        val growth = (most.sum() - least.sum()).coerceAtLeast(1)
                        val grown = IntArray(columns) { c -> least[c] + ((most[c] - least[c]).toLong() * spare / growth).toInt() }
                        // The pixels the shares rounded off, one each to the first columns: the table fills the room.
                        val left = space - grown.sum()
                        for (c in 0 until minOf(left, columns)) grown[c]++
                        grown
                    }
                }
                val lefts = IntArray(columns + 1)
                for (c in 0 until columns) lefts[c + 1] = lefts[c] + widthsOf[c] + lineWidth
                // Each row's cells are told where the row stands, below its line, before they are measured.
                val placeables = ArrayList<androidx.compose.ui.layout.Placeable>(measurables.size)
                var rowTop = exact.origin + line
                for ((index, measurable) in measurables.withIndex()) {
                    if (index > 0 && index % columns == 0) {
                        val previous = (index - columns until index).maxOf { (measurables[it].parentData as? Exact)?.heightOr(placeables[it].height) ?: 0f } * density
                        rowTop += previous + line
                    }
                    (measurable.parentData as? Exact)?.origin = rowTop
                    placeables += measurable.measure(Constraints.fixedWidth(widthsOf[index % columns]))
                }
                val rowCount = placeables.size / max(1, columns)
                val heights = FloatArray(rowCount) { r ->
                    (0 until columns).maxOf { c ->
                        val index = r * columns + c
                        val placeable = placeables.getOrNull(index) ?: return@maxOf 0f
                        ((measurables[index].parentData as? Exact)?.heightOr(placeable.height) ?: placeable.height.toFloat()) * density
                    }
                }
                val width = lefts[columns] + lineWidth
                // A line above each row and below the last, each a pixel.
                val tops = FloatArray(rowCount + 1)
                for (r in 0 until rowCount) tops[r + 1] = tops[r] + line + heights[r]
                val height = tops[rowCount] + line
                drawn.rows = IntArray(rowCount + 1) { tops[it].roundToInt() }
                drawn.columns = lefts
                exact.height = height / density
                layout(width, height.roundToInt()) {
                    for ((index, placeable) in placeables.withIndex()) {
                        val r = index / columns
                        val c = index % columns
                        placeable.place(lefts[c] + lineWidth, (tops[r] + line + (heights[r] - placeable.height) / 2).roundToInt())
                    }
                }
            }
        }
        if (sideways.maxValue > 0) {
            LaneBar(rememberScrollbarAdapter(sideways), Orientation.Horizontal, palette, Modifier.align(Alignment.BottomStart).fillMaxWidth())
        }
    }
}

/**
 * The footnotes as GitHub sets them: under a line, in 12 px text, a list 1rem in whose items hold paragraphs, so each
 * stands 1rem below the line or the one before (`li > p`).
 */
@Composable
private fun Footnotes(node: Footnotes, context: RenderContext, exact: Exact) {
    val look = remember(context.look) { context.look.sized(FOOTNOTE_SIZE) }
    val small = remember(context, look) { context.withLook(look) }
    val gaps = FloatArray(node.definitions.size + 1) { if (it == 0) 0f else BLOCK_GAP }
    Column(gaps, exact, Modifier.fillMaxWidth()) {
        val rule = remember { Exact().apply { height = 1f } }
        Box(Modifier.fillMaxWidth().height(1.dp).then(ExactData(rule)).drawBehind { drawRect(look.rule) })
        for ((index, definition) in node.definitions.withIndex()) {
            val itemExact = remember(definition) { Exact() }
            Box(Modifier.fillMaxWidth().then(ExactData(itemExact))) {
                Number("${index + 1}.", look, FOOTNOTE_INDENT, itemExact)
                Box(Modifier.padding(start = FOOTNOTE_INDENT.dp)) { Blocks(children(definition), small, Nest(inItem = true, lists = 1), itemExact) }
            }
        }
    }
}

/** GitHub's footnotes' text size, and their list's indent (`.footnotes ol { padding-left: 1rem }`). */
private const val FOOTNOTE_SIZE = 12f
private const val FOOTNOTE_INDENT = 16f

/**
 * The inline content of [node] as one paragraph of text in [style], on lines [lineHeight] CSS pixels apart, set as the
 * browser sets them ([TextLines]); its exact height told to [exact], with [extra] CSS pixels the box around it adds,
 * [inset] of them above the text. In the live view it is a [Leaf]: markup around carets is shown, and carets and
 * selections are drawn.
 */
@Composable
private fun Inline(
    node: Node, context: RenderContext, style: TextStyle, exact: Exact,
    lineHeight: Float = context.look.lineHeight, extra: Float = 0f, inset: Float = 0f, firstLine: Float = 0f,
    marker: Pair<Int, Int>? = null,
    preBuilt: BuiltInline? = null,
    unwrappedLayout: (() -> TextLayoutResult?)? = null,
) {
    val look = context.look
    val live = context.live
    val revealed by if (live == null) remember { mutableStateOf(emptySet<Node>()) } else remember(node, live.entry) { derivedStateOf { live.state.revealedIn(node, live.entry.shift) } }
    val pendingBreak by if (live == null) remember { mutableStateOf(false) } else remember(node, live.entry) { derivedStateOf { live.state.pendingHardBreak(node, live.entry.shift) } }
    val built = remember(node, look, revealed, pendingBreak, marker, style.fontSize, preBuilt) {
        if (preBuilt != null && revealed.isEmpty() && !pendingBreak && marker == null) preBuilt
        else InlineBuilder(context, revealed, style.fontSize.value, marker, pendingBreak).build(node)
    }
    val leaf = live?.let { remember(node) { Leaf(it, node) } }
    if (leaf != null) {
        leaf.map = built.map
        leaf.links = built.links
        LiveLeafEffect(leaf)
    }
    val size = style.fontSize.value
    val baseline = CssText.metrics(look.bodyFamilyName, size).baseline(lineHeight)
    // Inline code is set on a line of its own, in its font and at its size on the text's line height (GitHub's 1.5,
    // a heading's 1.25), which can reach lower than the text's: a line holding it is that much taller.
    val codeBoxes = remember(built, size, lineHeight) {
        if (built.boxes.isEmpty()) emptyList()
        else {
            val codeSize = CodeSet.of(node).scale * size
            val codeLine = CssText.unit(lineHeight / size * codeSize)
            val codeAbove = CssText.metrics(look.codeFamilyName, codeSize).baseline(codeLine)
            built.boxes.filter { it.third == BoxKind.CODE }.map { (from, to) -> InlineBox(from, to, codeAbove, codeLine - codeAbove) }
        }
    }
    // Where Chromium would not end a line that Compose would: after a `/` that a word follows, and between inline
    // code or a key and its padding, or the padding and the text it touches.
    val kept = remember(built) {
        val text = built.text.text
        if (built.boxes.isEmpty()) {
            val plainKept: (Int) -> Boolean = { at -> at > 0 && at < text.length && text[at - 1] == '/' && !text[at].isWhitespace() }
            plainKept
        } else {
            val held = HashSet<Int>(built.boxes.size * 4)
            for ((from, to) in built.boxes) {
                held += from + 1
                held += to - 1
                if (from > 0 && !text[from - 1].isWhitespace()) held += from
                if (to < text.length && !text[to].isWhitespace()) held += to
            }
            val boxedKept: (Int) -> Boolean = { at -> at in held || (at > 0 && at < text.length && text[at - 1] == '/' && !text[at].isWhitespace()) }
            boxedKept
        }
    }
    val decorate: DrawScope.(TextLayoutResult, Int, Float) -> Unit =
        if (built.boxes.isEmpty() && built.underlines.isEmpty()) NO_DECORATE
        else { layout, start, baseline ->
            drawBoxes(layout, start, baseline, built.boxes, look, CodeSet.of(node))
            drawUnderlines(layout, start, baseline, built.underlines, look)
        }
    TextLines(
        built.text, style, lineHeight, baseline, look.families, place = exact, report = exact,
        modifier = Modifier.fillMaxWidth(), inset = inset, extra = extra, boxes = codeBoxes, kept = kept, firstLine = firstLine,
        inlineContent = inlineContent(built, look), blank = BLANK_INLINE,
        decorate = decorate,
        leaf = leaf,
        unwrappedLayout = unwrappedLayout,
    )
}

/**
 * A live view block shown as source while a caret is in it: monospace if [code] (table, HTML), else body font in the
 * markup colour (rule, link definition).
 */
@Composable
private fun SourceBlock(node: Node, context: RenderContext, exact: Exact, code: Boolean) {
    val look = context.look
    val live = context.live ?: return
    val leaf = remember(node) { Leaf(live, node) }
    val text = remember(node) {
        val map = SourceMap()
        val source = live.source
        val built = buildAnnotatedString {
            for ((index, span) in node.sourceSpans.withIndex()) {
                if (index > 0) {
                    // Each line break between spans, blank lines' too (an HTML table's blocks stand apart), as one.
                    val before = node.sourceSpans[index - 1]
                    var from = before.inputIndex + before.length
                    val breaks = (from until span.inputIndex).filter { source[it] == '\n' }
                    for ((at, newline) in breaks.withIndex()) {
                        val to = if (at == breaks.lastIndex) span.inputIndex else newline + 1
                        map.add(length, 1, from, to - from)
                        append('\n')
                        from = to
                    }
                    if (breaks.isEmpty()) {
                        map.add(length, 1, from, span.inputIndex - from)
                        append('\n')
                    }
                }
                map.add(length, span.length, span.inputIndex, span.length)
                if (code) append(source.subSequence(span.inputIndex, span.inputIndex + span.length))
                else withStyle(SpanStyle(color = live.state.markupColour)) { append(source.subSequence(span.inputIndex, span.inputIndex + span.length)) }
            }
        }
        leaf.map = map
        built
    }
    LiveLeafEffect(leaf)
    val style = if (code) codeStyle(look) else bodyStyle(look)
    val lineHeight = if (code) look.codeLineHeight else look.lineHeight
    val baseline = if (code) CssText.metrics(look.codeFamilyName, look.codeFontSize).baseline(lineHeight) else CssText.metrics(look.bodyFamilyName, look.fontSize).baseline(lineHeight)
    TextLines(text, style, lineHeight, baseline, look.families, place = exact, report = exact, modifier = Modifier.fillMaxWidth(), softWrap = !code || node is HtmlBlock || node is HtmlTable, leaf = leaf)
}

/** The inline objects that are only room, drawing nothing: inline code's and keys' padding. */
private val BLANK_INLINE = setOf(PAD, HEADING_PAD, KEY_PAD)

/**
 * The room the padding round inline code, a heading's inline code or a key takes ([item] its inline content's name), or
 * null for any other content. Code is padded either side by its share of its em, in the text's ems as the text's size
 * sets it; a key by [KEY_PADDING].
 */
private fun paddingPlaceholder(item: String, density: Density): Placeholder? = when (item) {
    PAD -> Placeholder((CodeSet.TEXT.side * CodeSet.TEXT.scale).em, 1.sp, PlaceholderVerticalAlign.TextTop)
    HEADING_PAD -> Placeholder((CodeSet.HEADING.side * CodeSet.HEADING.scale).em, 1.sp, PlaceholderVerticalAlign.TextTop)
    KEY_PAD -> Placeholder(with(density) { KEY_PADDING.dp.toSp() }, 1.sp, PlaceholderVerticalAlign.TextTop)
    else -> null
}

/** The placeholders a block's text holds: the padding of code and keys, and its images. */
@Composable
private fun inlineContent(built: BuiltInline, look: MarkdownLook): Map<String, InlineTextContent> {
    if (!built.hasInline) return emptyMap()
    val density = LocalDensity.current
    val padding = remember(density) {
        BLANK_INLINE.associateWith { InlineTextContent(paddingPlaceholder(it, density)!!) {} }
    }
    if (built.images.isEmpty()) return padding
    val pictures = built.images.mapValues { (id, image) ->
        // Each picture takes the room of its own size once it is read, a 1 sp mark until then; one read before takes
        // its room in the first frame, so a block drawn again (as each edit does) never lays out without it.
        val picture by key(id) { produceState(Pictures.kept(image), image.path, image.url, Pictures.changes) { value = Pictures.read(image) } }
        // An animated one shows each frame its time, round and round, for as long as it is on the screen. Only the
        // isolated graphicsLayer drawing reads the frame: a new frame invalidates only the picture's layer, never
        // re-composing or re-recording the surrounding document (IDE-77).
        val shown = picture?.first
        val animated = (picture?.frames ?: 0) > 1
        val frame = key(id, picture) { playing(picture) }
        // A picture is as many CSS pixels as it has pixels, at every scale, standing on the line's baseline, as a
        // browser's img is.
        val size = if (shown == null) Placeholder(1.sp, 1.sp, PlaceholderVerticalAlign.AboveBaseline)
        else with(density) { Placeholder(shown.width.dp.toSp(), shown.height.dp.toSp(), PlaceholderVerticalAlign.AboveBaseline) }
        InlineTextContent(size) { _ ->
            if (shown != null) Spacer(
                Modifier.fillMaxSize()
                    .then(if (animated) Modifier.graphicsLayer() else Modifier)
                    .semantics { contentDescription = image.alt }
                    .drawBehind {
                        frame.value?.let {
                            val dst = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt())
                            val quality = if (dst.width == it.width && dst.height == it.height) androidx.compose.ui.graphics.FilterQuality.None else androidx.compose.ui.graphics.FilterQuality.Low
                            drawImage(it, dstSize = dst, filterQuality = quality)
                        }
                    },
            )
        }
    }
    return padding + pictures
}

/**
 * The boxes behind inline code and keys within one line of text, which begins at [start] of the whole, as GitHub draws
 * them: code's covers its font's ascent and descent as the browser rounds them and 0.2 of its em above and below,
 * from the line's baseline; a key's is 10 px of line in 4 px of padding and a 1 px border, its middle half the text's
 * x-height over the baseline (`vertical-align: middle`).
 */
private fun DrawScope.drawBoxes(layout: TextLayoutResult, start: Int, baseline: Float, boxes: List<Triple<Int, Int, BoxKind>>, look: MarkdownLook, set: CodeSet) {
    if (boxes.isEmpty()) return
    val length = layout.layoutInput.text.length
    val size = layout.layoutInput.style.fontSize.value
    val codeSize = set.scale * size
    val metrics = CssText.metrics(look.codeFamilyName, codeSize)
    val pad = set.above * codeSize
    val keyHalf = (KEY_LINE + 2f * KEY_PADDING) / 2f
    val keyMiddle = CssText.metrics(look.bodyFamilyName, size).xHeight / 2f
    val scale = density
    for ((from, to, kind) in boxes) {
        val a = (from - start).coerceIn(0, length)
        val b = (to - start).coerceIn(0, length)
        if (b <= a) continue
        val left = layout.getHorizontalPosition(a, true)
        val right = if (b == length) layout.size.width.toFloat() else layout.getHorizontalPosition(b, true)
        when (kind) {
            BoxKind.CODE -> {
                val top = baseline - (metrics.roundedAscent + pad) * scale
                val bottom = baseline + (metrics.roundedDescent + pad) * scale
                drawRoundRect(look.inlineCodeBackground, Offset(left, top), Size(right - left, bottom - top), CornerRadius(ROUNDING.dp.toPx()))
            }
            BoxKind.KEY -> {
                val top = baseline - (keyMiddle + keyHalf) * scale
                val bottom = baseline - (keyMiddle - keyHalf) * scale
                drawRoundRect(look.keyBackground, Offset(left, top), Size(right - left, bottom - top), CornerRadius(ROUNDING.dp.toPx()))
                val half = 0.5.dp.toPx()
                drawRoundRect(look.keyBorder, Offset(left + half, top + half), Size(right - left - 2 * half, bottom - top - 2 * half), CornerRadius(ROUNDING.dp.toPx()), style = Stroke(1.dp.toPx()))
            }
        }
    }
}

/**
 * The lines under links within one line of text, which begins at [start] of the whole, as GitHub draws them
 * (`text-underline-offset: .2rem`): 0.2 of the page's 16 px below the baseline the glyphs stand on, as thick as the text
 * font's underline, a pixel at least, in the link's colour.
 */
private fun DrawScope.drawUnderlines(layout: TextLayoutResult, start: Int, baseline: Float, underlines: List<IntRange>, look: MarkdownLook) {
    if (underlines.isEmpty()) return
    val input = layout.layoutInput
    val length = input.text.length
    val metrics = CssText.metrics(look.bodyFamilyName, input.style.fontSize.value)
    val top = kotlin.math.round(baseline + UNDERLINE_OFFSET * density)
    val thick = max(1f, kotlin.math.round(metrics.underline * density))
    for (run in underlines) {
        val a = (run.first - start).coerceIn(0, length)
        val b = (run.last + 1 - start).coerceIn(0, length)
        if (b <= a) continue
        // A line's spaces at its end hang past it, unlined.
        var end = b
        while (end > a && input.text[end - 1] == ' ' && end == length) end--
        if (end <= a) continue
        val left = layout.getHorizontalPosition(a, true)
        val right = if (end == length) layout.size.width.toFloat() else layout.getHorizontalPosition(end, true)
        drawRect(look.link, Offset(left, top), Size(right - left, thick))
    }
}

/** GitHub's `text-underline-offset: .2rem`, of its 16 px rem. */
private const val UNDERLINE_OFFSET = 0.2f * 16f

private const val PAD = "pad"

/** A key's padding and border, 4 px and 1 px, each side. */
private const val KEY_PAD = "key"

private const val HEADING_PAD = "heading pad"

/** What a footnote's link back to its reference shows. */
private const val BACK_LINK = "↩"

/**
 * How GitHub sets inline code: in text 85% of the text's size, padded 0.2 of its em above and below and 0.4 either
 * side; in a heading at the heading's size, padded 0.2 em either side only (`h1 code`, ...).
 */
private enum class CodeSet(val scale: Float, val above: Float, val side: Float, val pad: String) {
    TEXT(0.85f, 0.2f, 0.4f, PAD),
    HEADING(1f, 0f, 0.2f, HEADING_PAD);

    companion object {
        fun of(node: Node): CodeSet = if (node is Heading) HEADING else TEXT
    }
}

/** GitHub's keys: 10 px lines in 4 px of padding and a 1 px border, the text 11 px. */
private const val KEY_LINE = 10f
private const val KEY_PADDING = 5f

/** The corners of GitHub's code, blocks and keys. */
private const val ROUNDING = 6f

/** GitHub's pre's padding: 1rem. */
private const val CODE_PADDING = 16f

/** A code block's least height, its copy button's: 52 px. */
private const val CODE_LEAST = 52f

/** What stands in a code block's top right corner: whether its code was just copied, and whether the pointer is over a block that can run, in one state. */
@androidx.compose.runtime.Stable
private class Corner {
    private var shows by mutableIntStateOf(0)

    /** Whether its code was copied within two seconds. */
    var copied: Boolean
        get() = shows and COPIED != 0
        set(value) { shows = if (value) shows or COPIED else shows and COPIED.inv() }

    /** Whether the pointer is over a block that can run. */
    var over: Boolean
        get() = shows and OVER != 0
        set(value) { shows = if (value) shows or OVER else shows and OVER.inv() }

    /** Whether the pointer is on the copy button. */
    var hovered by mutableStateOf(false)

    private companion object {
        const val COPIED = 1
        const val OVER = 2
    }
}

/**
 * Hears the pointer over a block for its [corner]: a press on the copy button in the block's corner (where [button]; else
 * on any of what it is on, the button itself) puts [code] on [clipboard]. The word the block's fence
 * names, [runs], is looked up once the pointer itself moves over the block: a block that comes under a still pointer, as
 * the text scrolls, does nothing for it. Null where the document runs nothing.
 */
private data class CornerHearing(
    val corner: Corner, val code: String, val clipboard: ditto.ide.code.CodeClipboard, val button: Boolean, val runs: String?,
) : androidx.compose.ui.node.ModifierNodeElement<CornerHearingNode>() {
    override fun create() = CornerHearingNode(this)
    override fun update(node: CornerHearingNode) {
        node.hearing = this
    }
}

private class CornerHearingNode(var hearing: CornerHearing) : Modifier.Node(), androidx.compose.ui.node.PointerInputModifierNode {
    /** Where in the window the pointer came over the block; unspecified where it is not over it, or moved since. */
    private var entered = Offset.Unspecified
    private var moved = false

    override fun onPointerEvent(pointerEvent: androidx.compose.ui.input.pointer.PointerEvent, pass: androidx.compose.ui.input.pointer.PointerEventPass, bounds: androidx.compose.ui.unit.IntSize) {
        if (pass != androidx.compose.ui.input.pointer.PointerEventPass.Main) return
        val corner = hearing.corner
        val change = pointerEvent.changes.first()
        when (pointerEvent.type) {
            PointerEventType.Enter, PointerEventType.Move -> {
                corner.hovered = onButton(change.position, bounds)
                if (hearing.runs != null && !moved) lookForMove(change.position)
            }
            PointerEventType.Exit -> left()
            PointerEventType.Press -> if (onButton(change.position, bounds) && pointerEvent.changes.none { it.isConsumed }) {
                pointerEvent.changes.forEach { it.consume() }
                hearing.clipboard.text = hearing.code
                corner.copied = true
            }
        }
    }

    override fun onCancelPointerInput() = left()

    private fun left() {
        entered = Offset.Unspecified
        moved = false
        hearing.corner.hovered = false
        hearing.corner.over = false
    }

    private fun lookForMove(position: Offset) {
        val at = requireLayoutCoordinates().localToWindow(position)
        if (entered == Offset.Unspecified) {
            entered = at
        } else if ((at - entered).getDistanceSquared() >= 1f) {
            moved = true
            if (Notebook.runnerOf(hearing.runs ?: return) != null) hearing.corner.over = true
        }
    }

    private fun onButton(position: Offset, bounds: androidx.compose.ui.unit.IntSize): Boolean {
        if (!hearing.button) return true
        val density = requireDensity().density
        val inset = CORNER_INSET * density
        val side = CORNER_SIZE * density
        val x = bounds.width - position.x
        return x >= inset && x < inset + side && position.y >= inset && position.y < inset + side
    }
}

/** A corner button's side, its icon's, how far it stands in from the block's corner, and how far in the next one starts: the design's small icon buttons. */
private const val CORNER_SIZE = 20
private const val CORNER_ICON = 14
private const val CORNER_INSET = 8
private const val CORNER_NEXT = CORNER_INSET + CORNER_SIZE + 2

/** The copy button of a block shown as something other than code (a diagram), which hears the pointer itself. */
@Composable
private fun CopyButton(code: String, look: MarkdownLook, clipboard: ditto.ide.code.CodeClipboard, modifier: Modifier) {
    val corner = remember { Corner() }
    CopyIcon(corner, look, modifier, CornerHearing(corner, code, clipboard, button = false, runs = null))
}

/**
 * The copy button at a code block's top right: the design's small icon button, drawn here as every code block has one and
 * its parts (a tooltip, a press of its own) would cost each block. Under the pointer its ground shows; a click copies the
 * code ([CornerHearing]), and a check stands in the success colour for two seconds.
 */
@Composable
private fun CopyIcon(corner: Corner, look: MarkdownLook, modifier: Modifier, hears: Modifier = Modifier) {
    val copied = corner.copied
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000)
            corner.copied = false
        }
    }
    val icon = if (copied) CHECK_ICON else COPY_ICON
    Box(
        modifier.padding(CORNER_INSET.dp).width(CORNER_SIZE.dp).height(CORNER_SIZE.dp)
            .pointerHoverIcon(PointerIcon.Default)
            .semantics { contentDescription = "Copy" }
            .then(hears)
            .drawBehind {
                if (corner.hovered) drawRoundRect(look.hover, cornerRadius = CornerRadius(6.dp.toPx()))
                val unit = CORNER_ICON.dp.toPx() / 960
                val inset = (size.width - 960 * unit) / 2
                translate(inset, inset) {
                    scale(unit, unit, pivot = Offset.Zero) {
                        drawPath(icon, if (copied) look.success else look.muted)
                    }
                }
            },
    )
}

private val COPY_ICON by lazy { outlineOf(DittoIcons.ContentCopy) }
private val CHECK_ICON by lazy { outlineOf(DittoIcons.Check) }

/** The outline of one of the design's icons, on its field of 960 each way. */
private fun outlineOf(icon: ImageVector): Path {
    val group = icon.root.first() as VectorGroup
    return (group.first() as VectorPath).pathData.toPath().apply { translate(Offset(group.translationX, group.translationY)) }
}

/**
 * What stands in the text for an image: one character, as the layout counts an inline object as one. Longer text, as an
 * image's alt text, shifts every offset the layout reports after it, so the lines after an image broke in the wrong
 * places and the carets and selections there were drawn at the wrong ones.
 */
private const val OBJECT = "�"

private enum class BoxKind { CODE, KEY }

private class BuiltInline(
    val text: AnnotatedString,
    val boxes: List<Triple<Int, Int, BoxKind>>,
    val images: Map<String, ImageRef>,
    val map: SourceMap,
    val links: List<LinkSpan>,
    /** The runs of text underlined as links, pictures left out (CSS draws no line under a replaced element). */
    val underlines: List<IntRange> = emptyList(),
    /** Whether [text] contains any inline content placeholder (code/key padding or image). */
    val hasInline: Boolean = false,
)

/** An image in the text: a file beside the document, or a web address, with its alternative text. */
internal class ImageRef(val path: FilePath?, val url: String?, val alt: String)

/** The pictures read so far, by where they came from, the last 64 kept. */
internal object Pictures {
    private val lock = SynchronizedObject()

    /** Least recently used first: a read moves a picture to the end, a 65th picture lets the first go. */
    private val kept = LinkedHashMap<Any, Picture>()

    private fun lookup(key: Any): Picture? = synchronized(lock) { kept.remove(key)?.also { kept[key] = it } }

    private fun keep(key: Any, picture: Picture) = synchronized(lock) {
        kept.remove(key)?.takeIf { it !== picture }?.release()
        kept[key] = picture
        if (kept.size > 64) kept.keys.first().let { kept.remove(it)!!.release() }
    }

    /** How many pictures' files were written over ([rewritten]): what shows one reads it again. */
    var changes by mutableIntStateOf(0)
        private set

    /** [file] holds another picture now. */
    fun rewritten(file: FilePath) {
        synchronized(lock) { kept.remove(file)?.release() }
        changes++
    }

    /** The picture of [ref] where it was read already, null where not. */
    fun kept(ref: ImageRef): Picture? {
        val key: Any = ref.path ?: ref.url ?: return null
        return lookup(key)
    }

    /** The picture of [ref], null where it is not there or not a picture. */
    suspend fun read(ref: ImageRef): Picture? {
        val key: Any = ref.path ?: ref.url ?: return null
        lookup(key)?.let { return it }
        val picture = withContext(ditto.ide.ioDispatcher) {
            runCatching {
                val bytes = when {
                    ref.path != null -> Disk.bytes(ref.path)
                    ref.url != null && MarkdownPaste.isPicture(ref.url) -> decodeDataImage(ref.url)
                    else -> WebFetch.bytes(ref.url!!)
                } ?: return@runCatching null
                Picture.decode(bytes)
            }.getOrNull()
        }
        if (picture != null) keep(key, picture)
        return picture
    }
}

/** A link's display range in a live view leaf, opened with Ctrl+click. */
internal class LinkSpan(val start: Int, val end: Int, val destination: String)

/** The nearest block before [index] that is no comment round an output, each asked of [at]; null where none. */
internal inline fun seenBefore(index: Int, at: (Int) -> Node?): Node? {
    var i = index - 1
    while (i >= 0) {
        val node = at(i) ?: return null
        if (!NotebookOutput.isMarker(node)) return node
        i--
    }
    return null
}

/** Source start offset of [node] (its first span, or its first child's). */
internal fun startOf(node: Node?): Int? = node?.sourceSpans?.firstOrNull()?.inputIndex ?: node?.firstChild?.let(::startOf)

/** Source end offset of [node]. */
internal fun endOf(node: Node?): Int? = node?.sourceSpans?.lastOrNull()?.let { it.inputIndex + it.length } ?: node?.lastChild?.let(::endOf)

/** Follows a link to [destination]. Two for the same are equal, so a line with a link stays as it is laid out when its paragraph is built again. */
private data class Follows(val destination: String, val onLink: (String) -> Unit) : LinkInteractionListener {
    override fun onClick(link: LinkAnnotation) = onLink(destination)
}

/**
 * Builds a block's inline content: styled text, code and key boxes, images. In the live view it also builds the
 * [SourceMap], shows the markup of [revealed] nodes in the markup colour, and records links instead of attaching
 * click handlers.
 */
/** Builds a block's inline text, set at [size] pixels (a heading's own). */
private class InlineBuilder(
    val context: RenderContext,
    private val revealed: Set<Node> = emptySet(),
    private val size: Float = context.look.fontSize,
    private val marker: Pair<Int, Int>? = null,
    private val pendingBreak: Boolean = false,
) {
    private val boxes = ArrayList<Triple<Int, Int, BoxKind>>()
    private val images = LinkedHashMap<String, ImageRef>()
    private val look = context.look
    private val live = context.live
    private val map = SourceMap()
    private val links = ArrayList<LinkSpan>()
    private val linkLines = ArrayList<IntRange>()
    private var hasInline = false

    // Where the link being built began its underline; -1 outside a link.
    private var underlineFrom = -1

    /** Appends what [content] appends, underlined as GitHub underlines a link. */
    private fun AnnotatedString.Builder.underlined(content: AnnotatedString.Builder.() -> Unit) {
        val outer = underlineFrom
        if (outer >= 0) {
            content()
            return
        }
        underlineFrom = length
        content()
        if (length > underlineFrom) linkLines += underlineFrom until length
        underlineFrom = -1
    }

    private var codeSet = CodeSet.TEXT

    // A key's text stands as GitHub's box sets it: its 10 px line 5 px under the box's top, the box's middle half the
    // text's x-height over the text's baseline.
    private val keyShift: BaselineShift = run {
        val text = CssText.metrics(look.bodyFamilyName, size)
        val top = -(text.xHeight / 2f + (KEY_LINE + 2f * KEY_PADDING) / 2f)
        val below = top + KEY_PADDING + CssText.metrics(look.keyFamilyName, look.keyFontSize).baseline(KEY_LINE)
        BaselineShift(-below / look.keyFontSize)
    }

    fun build(node: Node): BuiltInline {
        codeSet = CodeSet.of(node)
        val text = buildAnnotatedString {
            if (live != null && marker != null) markup(marker.first, marker.second)
            val heading = node as? Heading
            val show = live != null && node in revealed
            // Heading markup: leading `#`s, closing `#`s, or a setext underline.
            val from = startOf(node)
            val to = endOf(node)
            if (show && heading != null && from != null && to != null) markup(from, startOf(node.firstChild) ?: to)
            // A list item's leaf holds its marker alone: its blocks have their own.
            if (node !is ListItem) for (child in children(node)) inline(child)
            if (show && heading != null && from != null && to != null && node.firstChild != null) markup(endOf(node.lastChild) ?: to, to)
            // Table cells in live view: map an empty cell to one space inside its pipes, and keep trailing spaces
            // typed by the caret visible instead of letting CommonMark's cell trim swallow them.
            if (live != null && node is TableCell && from != null && to != null) {
                if (node.firstChild == null) {
                    map.stand((from + 1).coerceAtMost(to))
                } else if (show) {
                    val lastEnd = endOf(node.lastChild) ?: to
                    val maxKeep = if (to > lastEnd && live.source[to - 1] == ' ') to - 1 else to
                    val keepTo = live.state.caretLimitIn(lastEnd, maxKeep, live.entry.shift)
                    if (keepTo > lastEnd) {
                        map.add(length, keepTo - lastEnd, lastEnd, keepTo - lastEnd)
                        append(live.source.subSequence(lastEnd, keepTo))
                    }
                }
            }
            // A footnote ends with a link back to its reference, as GitHub's does: a space, then ↩.
            val definition = node.parent as? FootnoteDefinition
            if (definition != null && node is Paragraph && node.next == null && !show) {
                val start = length
                append(' ')
                jump(referenceAnchor(definition.label)) { withStyle(SpanStyle(color = look.link)) { append(BACK_LINK) } }
                stands(start, 1 + BACK_LINK.length, to, to)
            }
        }
        return BuiltInline(text, boxes, images, map, links, linkLines, hasInline)
    }

    /**
     * Appends what [content] appends as a link to [destination] in the document itself: in the preview one clicked, in
     * the live view one Ctrl+clicked.
     */
    private fun AnnotatedString.Builder.jump(destination: String, content: AnnotatedString.Builder.() -> Unit) {
        if (live == null) {
            withLink(LinkAnnotation.Clickable(destination, linkInteractionListener = Follows(destination, context.onLink))) { underlined(content) }
        } else {
            val start = length
            underlined(content)
            links += LinkSpan(start, length, destination)
        }
    }

    /** Appends source [from]..[to] verbatim in the markup colour. */
    private fun AnnotatedString.Builder.markup(from: Int, to: Int) {
        val live = live ?: return
        if (to <= from) return
        map.add(length, to - from, from, to - from)
        withStyle(SpanStyle(color = live.state.markupColour)) { append(live.source.subSequence(from, to)) }
    }

    /** Whether [node]'s markup is shown (live view, caret inside). */
    private fun shows(node: Node): Boolean = live != null && node in revealed

    /** Appends [literal], mapped to [node]'s source. */
    private fun AnnotatedString.Builder.text(literal: String, node: Node, entities: Boolean = true) {
        val start = length
        append(literal)
        val live = live ?: return
        val from = startOf(node) ?: return
        val to = endOf(node) ?: return
        map.addText(start, literal, live.source, from, to, entities)
    }

    /** Maps the [length] characters appended at [display] to source [from]..[to] as a unit. */
    private fun stands(display: Int, length: Int, from: Int?, to: Int?) {
        if (live == null || from == null || to == null) return
        map.add(display, length, from, maxOf(0, to - from))
    }

    /** Appends [node]'s children in [style], with its surrounding markup when revealed. */
    private fun AnnotatedString.Builder.marked(node: Node, style: SpanStyle) {
        val show = shows(node)
        val from = startOf(node)
        val to = endOf(node)
        val inner = startOf(node.firstChild) ?: to
        val innerEnd = endOf(node.lastChild) ?: inner
        if (show && from != null && inner != null) markup(from, inner)
        withStyle(style) { children(node).forEach { inline(it) } }
        if (show && innerEnd != null && to != null) markup(innerEnd, to)
    }

    private fun AnnotatedString.Builder.inline(node: Node) {
        when (node) {
            is TextNode -> {
                // The spaces typed after a block's last word, which the parser leaves out of its text: in the live view,
                // with the caret in them, they are there, so the caret moves on over each.
                val live = live
                val from = startOf(node)
                val to = endOf(node)
                if (live != null && pendingBreak && node.next == null && node.parent is Paragraph && from != null && to != null && to > from && node.literal.endsWith('\\')) {
                    val body = node.literal.dropLast(1)
                    val start = length
                    append(body)
                    map.addText(start, body, live.source, from, to - 1, true)
                    val nlStart = length
                    append('\n')
                    stands(nlStart, 1, to, to + 1)
                } else {
                    var trimmed = to ?: 0
                    if (live != null && node.next == null && from != null && to != null && shows(node) && !node.literal.endsWith(' ')) {
                        while (trimmed > from && (live.source[trimmed - 1] == ' ' || live.source[trimmed - 1] == '\t')) trimmed--
                    }
                    if (live == null || from == null || to == null || trimmed == to) text(node.literal, node)
                    else {
                        val start = length
                        append(node.literal)
                        map.addText(start, node.literal, live.source, from, trimmed, true)
                        map.add(length, to - trimmed, trimmed, to - trimmed)
                        append(live.source.subSequence(trimmed, to))
                    }
                }
            }
            is SoftLineBreak -> {
                val start = length
                append(' ')
                stands(start, 1, endOf(node.previous), startOf(node.next))
            }
            is HardLineBreak -> {
                val from = endOf(node.previous)
                val to = startOf(node.next)
                val live = live
                // Show the break's backslash or spaces when revealed.
                val newline = if (live != null && from != null && to != null) (from until to).firstOrNull { live.source[it] == '\n' } ?: from else from
                if (shows(node) && from != null && newline != null) markup(from, newline)
                val start = length
                append('\n')
                stands(start, 1, newline, to)
            }
            is Emphasis -> marked(node, SpanStyle(fontStyle = FontStyle.Italic))
            is StrongEmphasis -> marked(node, SpanStyle(fontWeight = FontWeight.Bold))
            is Strikethrough -> marked(node, SpanStyle(textDecoration = TextDecoration.LineThrough))
            is Code -> {
                val from = startOf(node)
                val to = endOf(node)
                val live = live
                // Its marks: backticks, or an HTML tag's (a summary's `<code>`).
                val tag = live != null && from != null && live.source[from] == '<'
                val ticks = if (live == null || from == null || to == null) 0 else if (tag) (from until to).takeWhile { live.source[it] != '>' }.size + 1 else (from until to).takeWhile { live.source[it] == '`' }.size
                val closing = if (tag) "</code>".length else ticks
                boxed(BoxKind.CODE, SpanStyle(fontFamily = look.code, color = look.inlineCode, fontSize = (codeSet.scale * size).sp), from, to) {
                    if (shows(node) && from != null) markup(from, from + ticks)
                    val start = length
                    append(node.literal)
                    if (live != null && from != null && to != null) map.addText(start, node.literal, live.source, from + ticks, to - closing, entities = tag)
                    if (shows(node) && to != null) markup(to - closing, to)
                }
            }
            is Link -> {
                val destination = node.destination
                if (live == null && !context.linksStill) {
                    withLink(LinkAnnotation.Clickable(destination, TextLinkStyles(SpanStyle(color = look.link)), Follows(destination, context.onLink))) {
                        underlined { children(node).forEach { inline(it) } }
                    }
                } else {
                    val start = length
                    underlined { marked(node, SpanStyle(color = look.link)) }
                    if (live != null) links += LinkSpan(start, length, destination)
                }
            }
            is ImageNode -> {
                val id = "image${images.size}"
                // No line under a picture: a link's underline stops before it and goes on after.
                val linked = underlineFrom >= 0
                if (linked) {
                    if (length > underlineFrom) linkLines += underlineFrom until length
                    underlineFrom = -1
                }
                images[id] = imageOf(node.destination, altOf(node))
                val from = startOf(node)
                val to = endOf(node)
                if (shows(node) && from != null && to != null) {
                    // Revealed: source text, then the image. For inline base64 data URIs, collapse the payload to `…`
                    // so pasting or editing alt text never floods Live view with tens of kilobytes of base64 text.
                    val live = live
                    val raw = live?.source?.subSequence(from, to)?.toString()
                    val marker = ";base64,"
                    val markerAt = if (raw != null && MarkdownPaste.isPicture(node.destination)) raw.indexOf(marker, ignoreCase = true) else -1
                    val payloadStart = if (markerAt >= 0) from + markerAt + marker.length else -1
                    val payloadEnd = if (payloadStart >= 0 && raw != null && raw.endsWith(')')) to - 1 else -1
                    if (live != null && payloadStart >= 0 && payloadEnd - payloadStart > 16) {
                        markup(from, payloadStart)
                        val ellipsisAt = length
                        withStyle(SpanStyle(color = live.state.markupColour)) { append('…') }
                        stands(ellipsisAt, 1, payloadStart, payloadEnd)
                        markup(payloadEnd, to)
                    } else {
                        markup(from, to)
                    }
                    val start = length
                    hasInline = true
                    appendInlineContent(id, OBJECT)
                    stands(start, OBJECT.length, to, to)
                } else {
                    val start = length
                    hasInline = true
                    appendInlineContent(id, OBJECT)
                    stands(start, OBJECT.length, from, to)
                }
                if (linked) underlineFrom = length
            }
            is FootnoteReference -> {
                val from = startOf(node)
                val to = endOf(node)
                if (shows(node) && from != null && to != null) markup(from, to)
                else {
                    val start = length
                    // GitHub's: [1], 75% of the text, raised a third of the text's em (`vertical-align: super`).
                    jump(footnoteAnchor(node.label)) {
                        withStyle(SpanStyle(color = look.link, baselineShift = BaselineShift(1f / 3f / 0.75f), fontSize = (0.75f * size).sp)) { append("[${node.label}]") }
                    }
                    stands(start, node.label.length + 2, from, to)
                }
            }
            is Emoji -> {
                val from = startOf(node)
                val to = endOf(node)
                if (shows(node) && from != null && to != null) markup(from, to)
                else {
                    val start = length
                    append(node.characters)
                    stands(start, node.characters.length, from, to)
                }
            }
            is HtmlInline -> if (shows(node)) markup(startOf(node) ?: 0, endOf(node) ?: 0) else html(node)
            else -> children(node).forEach { inline(it) }
        }
    }

    // Where the <kbd> open began, which draws a key until its </kbd>.
    private var keyStart = -1

    // How many <u> opens await their </u>, which ends the underline.
    private var underlines = 0

    private fun AnnotatedString.Builder.html(node: HtmlInline) {
        val tag = node.literal
        val name = tag.trimStart('<', '/').takeWhile { it.isLetterOrDigit() }.lowercase()
        val start = length
        when {
            // What is not drawn shows as it is written.
            name in UNDRAWN_INLINE -> withStyle(SpanStyle(fontFamily = look.code)) { append(DATA.replace(tag) { it.groupValues[1] + "…" }) }
            name == "br" -> append('\n')
            name == "kbd" && !tag.startsWith("</") -> {
                keyStart = length
                hasInline = true
                appendInlineContent(KEY_PAD, " ")
                pushStyle(SpanStyle(fontFamily = look.key, color = look.keyForeground, fontSize = look.keyFontSize.sp, baselineShift = keyShift))
            }
            name == "u" && !tag.startsWith("</") -> {
                underlines++
                pushStyle(SpanStyle(textDecoration = TextDecoration.Underline))
            }
            name == "u" && underlines > 0 -> {
                underlines--
                pop()
            }
            name == "kbd" && keyStart >= 0 -> {
                pop()
                hasInline = true
                appendInlineContent(KEY_PAD, " ")
                boxes += Triple(keyStart, length, BoxKind.KEY)
                keyStart = -1
            }
        }
        if (length > start) stands(start, length - start, startOf(node), endOf(node))
    }

    /** Boxed text (code): padding each side, mapped to zero-length source at [from] and [to]. */
    private fun AnnotatedString.Builder.boxed(kind: BoxKind, style: SpanStyle, from: Int?, to: Int?, content: AnnotatedString.Builder.() -> Unit) {
        val start = length
        hasInline = true
        appendInlineContent(codeSet.pad, " ")
        stands(start, 1, from, from)
        withStyle(style) { content() }
        val end = length
        hasInline = true
        appendInlineContent(codeSet.pad, " ")
        stands(end, 1, to, to)
        boxes += Triple(start, length, kind)
    }

    /** The image [destination] names: a web address, a base64 data URI, or a file beside the document where there is one. */
    private fun imageOf(destination: String, alt: String): ImageRef {
        if (MarkdownPaste.isPicture(destination) || WEB_ADDRESS.matches(destination)) return ImageRef(null, destination, alt)
        val name = percentDecoded(destination.substringBefore('#').substringBefore('?').replace("+", "%2B")) ?: destination
        val file = context.base?.resolve(name)?.takeIf { Disk.isFile(it) }
        return ImageRef(file, null, alt)
    }

    private fun altOf(node: Node): String = buildString { for (child in children(node)) if (child is TextNode) append(child.literal) }
}

/** The HTML elements in a line of text that are not drawn, and that something would be missing without. */
private val UNDRAWN_INLINE = setOf("img", "video", "audio", "iframe", "svg", "hr", "input", "math", "canvas", "object", "embed")

/** A web address as an image names one: http or https, and no space or control character. */
private val WEB_ADDRESS = Regex("^https?://[^\\s\\p{Cntrl}]+$", RegexOption.IGNORE_CASE)


@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
private fun decodeDataImage(uri: String): ByteArray? {
    val comma = uri.indexOf(',')
    if (comma < 0 || comma + 1 >= uri.length) return null
    val payload = uri.substring(comma + 1).let { if (it.any(Char::isWhitespace)) it.filterNot(Char::isWhitespace) else it }
    return runCatching { kotlin.io.encoding.Base64.decode(payload) }.getOrNull()
}

/** [text] with its `%xx` escapes read as UTF-8 bytes, as Java's URLDecoder reads them; null where an escape is not two hex digits or the bytes are not UTF-8. */
internal fun percentDecoded(text: String): String? {
    if ('%' !in text) return text
    val bytes = ArrayList<Byte>(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '%') {
            val code = text.substring(i + 1, minOf(i + 3, text.length)).takeIf { it.length == 2 }?.toIntOrNull(16) ?: return null
            bytes += code.toByte()
            i += 3
        } else {
            for (b in c.toString().encodeToByteArray()) bytes += b
            i++
        }
    }
    return runCatching { bytes.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrNull()
}
