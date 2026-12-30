package ditto.ide.markdown

import toolkit.ui.middleButtonAutoScroll
import toolkit.text.loc
import toolkit.ui.wheelLines
import toolkit.ui.wheelNotches
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Text as DittoText
import ditto.ide.DittoParts
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isCtrlPressed as pointerCtrl
import androidx.compose.ui.input.pointer.isMetaPressed as pointerMeta
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import toolkit.ui.windowPlace
import androidx.compose.ui.input.pointer.isShiftPressed as pointerShift
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeKeys
import ditto.ide.code.CodeTheme
import ditto.ide.code.EditKind
import ditto.ide.code.KeyView
import ditto.ide.code.LineRows
import ditto.ide.code.Place
import ditto.ide.code.RowMoves
import ditto.ide.code.Selection
import ditto.ide.code.TextBuffer
import ditto.commonmark.ext.footnotes.FootnoteDefinition
import ditto.commonmark.ext.gfm.tables.TableBlock
import ditto.commonmark.ext.gfm.tables.TableCell
import ditto.commonmark.node.Block
import ditto.commonmark.node.BlockQuote
import ditto.commonmark.node.CustomBlock
import ditto.commonmark.node.Document
import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.HardLineBreak
import ditto.commonmark.node.Heading
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.HtmlInline
import ditto.commonmark.node.IndentedCodeBlock
import ditto.commonmark.node.LinkReferenceDefinition
import ditto.commonmark.node.ListItem
import ditto.commonmark.node.Node
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.SoftLineBreak
import ditto.commonmark.node.SourceSpan
import ditto.commonmark.node.Text as TextNode
import toolkit.files.FilePath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * WYSIWYG Markdown editing (like Typora or Obsidian's live preview). Renders exactly as [MarkdownView]. Markup of the
 * node containing a caret (link URL, heading `#`s, emphasis marks) is shown in a faint colour; elsewhere it is hidden.
 * Rules, tables (outside cells), HTML blocks and link definitions show their source while a caret is in them. Clicking
 * a task box toggles it. Edits go to [editor]'s text, so undo and the other modes share it. Keys are [CodeKeys] except
 * those in [LiveKeys]. Ctrl+click opens a link ([onLink]); [onKey] gets each key first.
 */
@Composable
fun MarkdownLive(
    editor: CodeEditor,
    theme: CodeTheme,
    modifier: Modifier = Modifier,
    base: FilePath? = null,
    onLink: (String) -> Unit = {},
    focusRequester: FocusRequester = remember { FocusRequester() },
    /**
     * Each time it changes to above 0, the text takes the keyboard, asked where its focus node is made, so it is there
     * by then: a tab brought forward asks with its count of times shown.
     */
    takeKeys: Int = 0,
    onKey: (KeyEvent) -> Boolean = { false },
    /** Told of text typed. */
    onTyped: (String) -> Unit = {},
    /** The misspelled words, which it underlines. */
    spelling: ditto.ide.code.SpellMarks? = null,
    /** Told of a right click on the text, the place under it and the point in the window, for a menu to open there. */
    onContextMenu: ((Place, androidx.compose.ui.unit.IntOffset) -> Unit)? = null,
    /** Drawn over the view, given where its text is, as a code view's is. */
    overlay: @Composable (ditto.ide.code.CodeLayoutInfo) -> Unit = {},
    /** What runs its code blocks and keeps what they did, where they can run. */
    cells: Notebook? = null,
    /** The document's Find, which here searches the words as they show ([LiveFind]); its panel is the caller's to draw. */
    find: ditto.ide.FindState? = null,
) {
    val look = remember(theme) { MarkdownLook.of(theme) }
    val state = remember(editor) { LiveState(editor) }
    // Commands run from the keymap scroll this view that had the keyboard last, and break and join its blocks as Live does.
    androidx.compose.runtime.DisposableEffect(editor, state) {
        onDispose { if (editor.keyboardIn === state) editor.keyboardIn = null }
    }
    state.theme = theme
    state.look = look
    state.density = LocalDensity.current.density
    state.onLink = onLink
    state.spelling = spelling
    state.onContextMenu = onContextMenu
    state.requestFocus = { focusRequester.requestFocus() }
    state.scope = rememberCoroutineScope()
    editor.rows = state
    // Parse after each change; unchanged blocks are reused.
    val revision = editor.revision
    val entries = remember(revision, state.expansions) { state.reparse() }
    val gap by remember(entries) { derivedStateOf { state.gapAt() } }
    val items = remember(entries, gap) { state.itemsWith(gap) }
    // Asked once here, not by each block: until a block is run, none does anything for it.
    val ran = cells?.started == true
    state.assist = cells?.assist
    // The same function whatever the host's, which may be a new one at each key: every block is given it.
    val currentOnLink by androidx.compose.runtime.rememberUpdatedState(onLink)
    val follow = remember { { link: String -> currentOnLink(link) } }
    val context = remember(look, theme, base, follow, cells, ran) { RenderContext(look, Page(theme, base, follow, cells, ran)) }
    val starts = remember { BlockStarts() }

    // Caret blink while focused; any edit or move restarts it visible.
    LaunchedEffect(editor, state.focused) {
        if (!state.focused) return@LaunchedEffect
        // The text and carets as they stand as the view takes the keyboard, which bring nothing back.
        var first = true
        snapshotFlow { editor.revision to editor.selections }.collectLatest {
            // An edit or a move since, from wherever it came, brings a caret put away back.
            if (!first) state.away = false
            first = false
            state.blink = 0
            while (isActive) {
                delay(530)
                state.blink++
            }
        }
    }
    if (find != null) DisposableEffect(find) {
        val words = LiveFind()
        find.shown = words
        onDispose { if (find.shown === words) find.shown = null }
    }
    // Scroll the primary caret into view; when the text did not change, start scrolling before the next frame.
    LaunchedEffect(editor) {
        var first = true
        snapshotFlow { editor.reveals }.collect {
            // Asked to show the caret since: one put away (Escape) comes back, with the markup round a match Find selected.
            if (!first) state.away = false
            val ready = !first && state.parsedRevision == editor.revision
            first = false
            if (ready) state.reveal(immediate = true)
            withFrameNanos { }
            state.reveal()
            // That frame's layout may still be the one before the caret moved: a table standing as its source, a section
            // closed. Looked at once more after the next, without holding up a later move.
            launch {
                withFrameNanos { }
                state.reveal()
            }
        }
    }
    LaunchedEffect(state) {
        withFrameNanos { }
        ditto.ide.OpenTrail.step("first frame", "live markdown")
    }
    // A huge text's parts are read as they come near the view; spelling follows the lines in sight.
    LaunchedEffect(state) {
        // The text's revision too: an edit can put parts in view back to not read (its definitions changed).
        snapshotFlow { editor.revision to state.list.layoutInfo.visibleItemsInfo.let { if (it.isEmpty()) null else it.first().index to it.last().index } }.collect { (_, shown) ->
            if (shown != null) state.inSight(shown.first, shown.second)
        }
    }
    LaunchedEffect(takeKeys) { if (takeKeys > 0) focusRequester.requestFocus() }
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (!windowFocused) {
            state.clearCtrl()
            editor.clearModifiers()
        }
    }
    DisposableEffect(state) {
        state.open()
        onDispose {
            state.close()
            if (editor.rows === state) editor.rows = LineRows(editor.buffer)
        }
    }

    val scrollbar = remember(state) { MarkdownScrollbar(state.list) }
    val laneBlocks = remember(items, revision) {
        val buffer = editor.buffer
        LaneBlocks(EntryIds(items), IntArray(items.size) { items[it].lines(buffer) }) {
            var line = 0
            IntArray(items.size) { i ->
                val first = items[i].from?.let { buffer.placeOf(it + items[i].shift).line } ?: line
                line = first + items[i].lines(buffer)
                first
            }
        }
    }
    val density = LocalDensity.current.density
    androidx.compose.runtime.SideEffect {
        scrollbar.blocks = laneBlocks
        scrollbar.palette = theme.palette
        scrollbar.density = density
        scrollbar.lineHeight = look.lineHeight * density
    }
    Box(
        modifier.background(look.background)
            .markdownScrollbar(scrollbar)
            .onGloballyPositioned {
                if (state.root == null) ditto.ide.OpenTrail.step("first layout", "live markdown")
                state.root = it
            }
            .focusRequester(focusRequester)
            .onFocusChanged {
                state.focused = it.isFocused
                if (it.isFocused) editor.keyboardIn = state
                else {
                    state.clearCtrl()
                    editor.clearModifiers()
                    cells?.assist?.completion?.close()
                }
            }
            .focusable()
            .windowPlace(state.windowPlace)
            .onKeyEvent { event ->
                state.ctrlKey(event)
                // Escape closes Find before it puts the caret away; Find's own keys come after the host's.
                find?.escapeKey(event) == true || state.awayKey(event) ||
                    CodeKeys.handle(editor, event, state, onTyped, null, host = { onKey(it) || find?.editorKey(it) == true })
            }
            .pointerHoverIcon(state.pointerIcon)
            .pointerInput(state) { state.pointer(this, focusRequester) },
    ) {
        // Laid out as the preview is: its padding, its gaps.
        val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 0)
        // Output block positions are tracked only once a block has run, so an unrun document allocates nothing extra.
        val inOutput = if (ran) remember(items) { outputMask(items) } else null
        androidx.compose.runtime.CompositionLocalProvider(LocalMarkdownTextMeasurer provides measurer) {
            LazyColumn(Modifier.fillMaxSize().middleButtonAutoScroll(state.list), state = state.list, userScrollEnabled = false, contentPadding = pagePadding(ran)) {
                itemsIndexed(
                    items,
                    key = { _, entry -> entry.id },
                    contentType = { index, entry ->
                        val seam = inOutput != null && index > 0 && !inOutput[index] && entry.node !is Gap && entry.from != null
                        blockContentType(entry.node) + if (seam) 16 else 0
                    },
                ) { index, entry ->
                    val above = context.gapAbove(seenBefore(index) { items.getOrNull(it)?.node }, entry.node)
                    val seamAt = if (inOutput != null && index > 0 && !inOutput[index] && entry.node !is Gap) {
                        entry.from?.let { it + entry.shift }
                    } else null
                    LiveItem(state, entry, context, index, starts, above, 0f, cells = if (seamAt != null) cells else null, insertAt = seamAt)
                }
            }
        }
        val layout = remember(state) {
            object : ditto.ide.code.CodeLayoutInfo {
                override fun caretRect(place: Place) = state.caretRect(place)
                override fun placeAt(point: Offset) = state.placeAt(point) ?: Place(0, 0)
                override val visibleHeight: Float get() = state.root?.size?.height?.toFloat() ?: Float.MAX_VALUE
            }
        }
        overlay(layout)
        state.assist?.let { assist ->
            assist.completion.Popup(layout)
            state.problem?.let { NotebookProblemTip(it.message.orEmpty(), it.start, layout) }
        }
    }
}

/** Marks every top-level entry that belongs to a `<!-- output --> ... <!-- /output -->` region. */
private fun outputMask(items: List<TopEntry>): BooleanArray {
    val mask = BooleanArray(items.size)
    var inside = false
    for ((i, entry) in items.withIndex()) {
        val node = entry.node
        if (node is HtmlBlock) {
            val trimmed = node.literal.trim()
            if (trimmed == "<!-- output -->") {
                mask[i] = true
                inside = true
                continue
            }
            if (trimmed == "<!-- /output -->") {
                mask[i] = true
                inside = false
                continue
            }
        }
        if (inside) mask[i] = true
    }
    return mask
}

/** One top-level block. All parameters are stable, so unchanged blocks skip recomposition and layout. */
@Composable
private fun LiveItem(
    state: LiveState,
    entry: TopEntry,
    context: RenderContext,
    index: Int,
    starts: BlockStarts,
    above: Float,
    below: Float,
    cells: Notebook? = null,
    insertAt: Int? = null,
) {
    val block = remember(entry) { LiveBlock(state, entry) }
    val blockContext = remember(context, block) { context.inBlock(block) }
    if (cells == null || insertAt == null) {
        TopBlock(index, starts, above, below) { exact -> Block(entry.node, blockContext, Nest(), exact) }
        return
    }
    Box(Modifier.fillMaxWidth()) {
        TopBlock(index, starts, above, below) { exact -> Block(entry.node, blockContext, Nest(), exact) }
        val seamHeight = above.coerceAtLeast(20f)
        InsertBlockSeam(
            seamHeight,
            cells,
            { insertAt },
            state,
            Modifier.align(Alignment.TopCenter).offset(y = ((above - seamHeight) / 2f).dp),
        )
    }
}

/**
 * Hover zone between notebook blocks (IDE-163): invisible until hovered, reveals a subtle hairline and `+ Code` / `+ Text`
 * pills without shifting block layout. Active only once a block in the document has run.
 */
@Composable
private fun InsertBlockSeam(
    heightDp: Float,
    notebook: Notebook,
    offset: () -> Int,
    state: LiveState,
    modifier: Modifier = Modifier,
) {
    var hovered by remember { mutableStateOf(false) }
    Box(
        modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .pointerHoverIcon(PointerIcon.Default)
            .pointerInput(notebook) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter, PointerEventType.Move -> hovered = true
                            PointerEventType.Exit -> hovered = false
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (hovered) {
            DittoParts {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val colors = Ditto.colors
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant))
                    Row(
                        Modifier
                            .background(colors.surface, RoundedCornerShape(999.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                        Arrangement.spacedBy(4.dp),
                        Alignment.CenterVertically,
                    ) {
                        InsertPill("+ Code".loc, "Insert code block".loc) {
                            hovered = false
                            notebook.insertBlock(offset(), code = true)
                            state.requestFocus?.invoke()
                        }
                        InsertPill("+ Text".loc, "Insert text block".loc) {
                            hovered = false
                            notebook.insertBlock(offset(), code = false)
                            state.requestFocus?.invoke()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InsertPill(label: String, description: String, onClick: () -> Unit) {
    val colors = Ditto.colors
    Box(
        Modifier
            .semantics { contentDescription = description }
            .pointerHoverIcon(PointerIcon.Hand)
            .background(colors.surfaceHigh, RoundedCornerShape(999.dp))
            .pressed(label) { onClick() }
            .padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        DittoText(label, style = Ditto.type.caption, color = colors.accentText)
    }
}

/** A blank line between blocks with the caret on it, shown as an empty paragraph. */
internal class Gap(line: Int, offset: Int, length: Int) : CustomBlock() {
    init {
        sourceSpans = listOf(SourceSpan.of(line, 0, offset, length))
    }
}

/** [entries] with [gap] standing at [at], without copying [entries] when the caret enters a blank line. */
private class GapList(private val entries: List<TopEntry>, private val at: Int, private val gap: TopEntry) : AbstractList<TopEntry>(), RandomAccess {
    override val size: Int get() = entries.size + 1
    override fun get(index: Int): TopEntry = when {
        index < at -> entries[index]
        index == at -> gap
        else -> entries[index - 1]
    }
}

/** Lazy view of [items]'s ids for [LaneBlocks], avoiding a full-document `List<Long>` copy on every edit. */
private class EntryIds(private val items: List<TopEntry>) : AbstractList<Any>(), RandomAccess {
    override val size: Int get() = items.size
    override fun get(index: Int): Any = items[index].id
}

/**
 * A part of a huge text not read yet ([MarkdownSections]): [lines] lines from [line], at [offset], [length] characters
 * long. It stands where its blocks will, as tall as its lines would be as text, until it comes near the view.
 */
internal class Pending(val line: Int, val lines: Int, offset: Int, length: Int) : CustomBlock() {
    init {
        sourceSpans = listOf(SourceSpan.of(line, 0, offset, length))
    }
}

/**
 * A top-level block. Kept across edits while its text is unchanged. Compared by identity; [shift] is read at use
 * sites, not in composition.
 */
@Stable
internal class TopEntry(val node: Node, val id: Long, val key: String?) {
    /** Added to the node offsets to get offsets in the current text. */
    var shift = 0

    /** Where [node] starts and ends ([startOf], [endOf]), found once: every key asks it of every block. */
    val from: Int? = startOf(node)
    val to: Int? = endOf(node)

    private var lines = 0

    /** How many lines of [buffer] it stands on, found once: an edit in it makes another entry. */
    fun lines(buffer: TextBuffer): Int {
        if (lines == 0) {
            val from = from
            val to = to
            lines = if (from == null || to == null) 1
            else (buffer.placeOf(maxOf(0, to + shift - 1)).line - buffer.placeOf(from + shift).line + 1).coerceAtLeast(1)
        }
        return lines
    }
}

/** Rendering context for one top-level block of the live view. */
@Stable
internal class LiveBlock(val state: LiveState, val entry: TopEntry) {
    /** The current text, indexed by the block's node offsets. */
    val source: CharSequence get() = Shifted(state.text, entry.shift)
}

/** [text] offset by [shift]: index `i` here is `i + shift` in [text]. */
private class Shifted(val text: CharSequence, val shift: Int) : CharSequence {
    override val length: Int get() = text.length - shift
    override fun get(index: Int): Char = text[index + shift]
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex + shift, endIndex + shift)
    override fun toString(): String = text.subSequence(maxOf(0, shift), text.length).toString()
}

/**
 * An editable text run (paragraph, heading, table cell, code block, source block): its source map ([map]), line
 * geometry ([hits]) and screen position. Draws its own selections and carets.
 */
internal class Leaf(val block: LiveBlock, val node: Node) {
    val hits = TextHits()
    var map = SourceMap()
    var links: List<LinkSpan> = emptyList()
    var coordinates: LayoutCoordinates? = null
    private val state get() = block.state
    private val shift get() = block.entry.shift

    /** Start and end offsets in the current text. */
    val start: Int get() = (if (map.isEmpty) startOf(node) ?: 0 else map.sourceStart) + shift
    val end: Int get() = (if (map.isEmpty) endOf(node) ?: 0 else map.sourceEnd) + shift

    /** Rendered text length. */
    val length: Int get() = map.length

    val attached: Boolean get() = coordinates?.isAttached == true

    /** An empty list item with its marker hidden takes a caret after its marker, where its text goes. */
    fun toSource(display: Int, after: Boolean = false): Int = when {
        !map.isEmpty -> map.toSource(display, after) + shift
        node is ListItem -> end
        else -> start
    }

    fun toDisplay(offset: Int): Int = if (map.isEmpty) 0 else map.toDisplay(offset - shift)

    /** Whether some selection holds text of it. */
    val selected: Boolean get() = state.editor.let { editor -> editor.selections.any { !it.empty && editor.buffer.offsetOf(it.start) < end && editor.buffer.offsetOf(it.end) > start } }

    /** Brings a place in a table wider than the view into sight sideways. */
    val bringer = androidx.compose.foundation.relocation.BringIntoViewRequester()

    /** Marks the matches Find found in it, the current one in its own colour. */
    private fun DrawScope.drawFound() {
        val editor = state.editor
        val found = editor.found?.takeIf { it.revision == editor.revision } ?: return
        val from = start
        val to = end
        // The first match that ends after its start.
        var low = 0
        var high = found.ends.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (found.ends[mid] <= from) low = mid + 1 else high = mid
        }
        val palette = state.theme.palette
        var i = low
        while (i < found.starts.size && found.starts[i] < to) {
            val current = i == found.current
            val border = if (current) palette.searchMatchCurrentBorder else palette.searchMatchBorder
            for (box in hits.boxes(toDisplay(max(found.starts[i], from)), toDisplay(min(found.ends[i], to)))) {
                drawRect(if (current) palette.searchMatchCurrent else palette.searchMatch, box.topLeft, box.size)
                if (border != null) drawRect(border, box.topLeft, box.size, style = androidx.compose.ui.graphics.drawscope.Stroke(density))
            }
            i++
        }
    }

    fun drawSelections(scope: DrawScope) = with(scope) {
        val editor = state.editor
        val buffer = editor.buffer
        val colour = state.theme.palette.selection
        for (selection in editor.selections) {
            if (selection.empty) continue
            val from = max(buffer.offsetOf(selection.start), start)
            val to = min(buffer.offsetOf(selection.end), end)
            if (to <= from) continue
            for (box in hits.boxes(toDisplay(from), toDisplay(to))) drawRect(colour, box.topLeft, box.size)
        }
        drawFound()
    }

    /** Underlines the link that Ctrl and the pointer are on, in the link's colour: a Ctrl+click opens it. */
    /** Underlines the misspelled words in this run of text, as a code view does. */
    fun drawSpelling(scope: DrawScope) = with(scope) {
        val spelling = state.spelling ?: return@with
        if (spelling.revision != state.editor.revision) return@with
        val colour = state.theme.palette.warning
        for (word in spelling.words) {
            val from = word.range.first
            val to = word.range.last + 1
            if (from < start || to > end) continue
            for (box in hits.boxes(toDisplay(from), toDisplay(to))) squiggle(colour, box.left, box.right, box.bottom - 1.5f * density, density)
        }
    }

    /** Underlines the problems found in this block's code, as a code view does. */
    fun drawProblems(scope: DrawScope) = with(scope) {
        val assist = state.assist ?: return@with
        if (node !is ditto.commonmark.node.FencedCodeBlock) return@with
        val problems = assist.problems
        if (problems.size == 0) return@with
        problems.version
        val buffer = state.editor.buffer
        for (problem in problems.on(buffer.placeOf(start).line, buffer.placeOf(end).line)) {
            val from = max(buffer.offsetOf(problem.start), start)
            val to = min(buffer.offsetOf(problem.end), end)
            if (to <= from) continue
            val colour = if (problem.error) state.theme.palette.error else state.theme.palette.warning
            for (box in hits.boxes(toDisplay(from), toDisplay(to))) squiggle(colour, box.left, box.right, box.bottom - 1.5f * density, density)
        }
    }

    fun drawCarets(scope: DrawScope) = with(scope) {
        if (!state.caretShown) return@with
        val buffer = state.editor.buffer
        for (selection in state.editor.selections) {
            val offset = buffer.offsetOf(selection.caret)
            if (state.ownerOf(offset) !== this@Leaf) continue
            val box = hits.caret(toDisplay(offset).coerceIn(0, length), max(1f, density))
            drawRect(state.theme.palette.caret, box.topLeft, box.size)
        }
    }
}

/** Registers [leaf] with its view while composed. */
@Composable
internal fun LiveLeafEffect(leaf: Leaf) {
    DisposableEffect(leaf) {
        leaf.block.state.register(leaf)
        onDispose { leaf.block.state.unregister(leaf) }
    }
}

/** Caret on a blank line between blocks: insert before item [index]; the line's number, offset and length. */
internal data class GapAt(val index: Int, val line: Int, val offset: Int, val length: Int)

/**
 * Live view state: parsed blocks, registered leaves, caret blink. As [RowMoves], moves carets by rendered rows: up and
 * down keep the x position, Home and End go to row ends, Left and Right skip hidden markup and blank lines.
 */
@Stable
internal class LiveState(
    val editor: CodeEditor,
    /** Past how many characters the text is read in parts; and the least lines a part holds ([MarkdownSections]). */
    private val partsPast: Int = SECTIONED_CHARS,
    private val partLines: Int = MarkdownSections.LINES,
    /** Blocks of parts read held before those far from the view are let go of. */
    private val keep: Int = KEPT,
    /** Characters past which a paragraph beside a change is not read again with it. */
    private val longParagraph: Int = LONG_PARAGRAPH,
) : KeyView, RowMoves {
    lateinit var theme: CodeTheme
    lateinit var look: MarkdownLook
    var density = 1f
    var spelling: ditto.ide.code.SpellMarks? = null

    /** What finds the problems in the blocks that run, once the document was run; and the one the pointer is on. */
    var assist: NotebookAssist? = null
    var problem: ditto.ide.code.CodeMark? by mutableStateOf(null)
        private set

    /** Told of a right click, with the place and the window point; null where the view has no menu. */
    var onContextMenu: ((Place, androidx.compose.ui.unit.IntOffset) -> Unit)? = null
    val windowPlace = toolkit.ui.WindowPlace()
    var onLink: (String) -> Unit = {}
    var requestFocus: (() -> Unit)? = null
    lateinit var scope: CoroutineScope

    /** The editor's text, read where it lies: no copy of it is made or kept up to date. */
    val text: CharSequence = ditto.ide.code.BufferText(editor.buffer)

    // Whether the text was read once; and whether it is read in parts ([MarkdownSections]), as a huge one is.
    private var read = false
    private var sectioned = false

    /** Counts the parts read or let go of ([expandAround]), so the view composes their blocks. */
    var expansions by mutableIntStateOf(0)
        private set

    // Range changed since the last parse, in current offsets, and the length change.
    private var dirtyFrom = Int.MAX_VALUE
    private var dirtyTo = -1
    private var grown = 0
    private var definitionTouched = false

    private var subscription: AutoCloseable? = null

    /** Starts following buffer changes; [close] stops. */
    fun open() {
        if (subscription == null) subscription = editor.buffer.listen(::changed)
    }

    /** The sections opened and closed by hand, by where each begins, which follows the text's changes. */
    private var toggled by mutableStateOf<Map<Int, Boolean>>(emptyMap())

    /** Whether [details] is open: as it was last clicked, else as its tag says, and always with a caret past its summary. */
    fun isOpen(details: HtmlDetails, shift: Int): Boolean {
        val from = startOf(details) ?: return details.open
        return holdsCaret(details, shift) || toggled[from + shift] ?: details.open
    }

    // Whatever is put away (Escape), so the text about a caret does not go from under it.
    private fun holdsCaret(details: HtmlDetails, shift: Int): Boolean {
        val from = endOf(details.head) ?: return false
        val to = endOf(details) ?: return false
        return editor.selections.any { editor.buffer.offsetOf(it.caret) - shift in from + 1..to }
    }

    /** Opens [details], or closes it, a caret in it going to its summary. */
    fun toggle(details: HtmlDetails, shift: Int) {
        val from = startOf(details) ?: return
        val open = isOpen(details, shift)
        if (open && holdsCaret(details, shift)) {
            placeCaret(endOf(details.head.lastChild) ?: endOf(details.head), shift)
            away = true
        }
        toggled = toggled + (from + shift to !open)
    }

    /** Puts the caret at [offset] of a node [shift] on, and the keyboard here. */
    fun placeCaret(offset: Int?, shift: Int) {
        editor.selectOne(editor.buffer.placeOf(((offset ?: return) + shift).coerceIn(0, text.length)))
        away = false
        requestFocus?.invoke()
    }

    /** Whether a caret is in [tags], a section's opening or closing tag, and in none of the blocks it holds. */
    fun inTags(tags: Node, shift: Int): Boolean {
        val from = startOf(tags) ?: return false
        val to = endOf(tags) ?: return false
        return caretsAt(shift).any { caret -> caret in from..to && generateSequence(tags.firstChild) { it.next }.none { caret in (startOf(it) ?: -1)..(endOf(it) ?: -2) } }
    }

    /** How the tables show: sorted, or a page of one. */
    val tables = TablesShown()

    private fun changed(change: ditto.ide.code.TextChange) {
        tables.changed(change, editor.buffer.offsetOf(change.start))
        if (toggled.isNotEmpty()) {
            val at = editor.buffer.offsetOf(change.start)
            val delta = change.insertedLength - change.removedLength
            toggled = toggled.entries.mapNotNull { (from, open) -> if (from >= at + change.removedLength) from + delta to open else if (from < at) from to open else null }.toMap()
        }
        if (read) {
            val at = editor.buffer.offsetOf(change.start)
            val delta = change.insertedLength - change.removedLength
            val end = at + change.insertedLength
            dirtyTo = max(end, if (dirtyTo >= at + change.removedLength) dirtyTo + delta else -1)
            dirtyFrom = min(dirtyFrom, at)
            grown += delta
            if ("]:" in change.removed || "]:" in change.inserted) definitionTouched = true
        }
    }

    fun close() {
        subscription?.close()
        subscription = null
        read = false
    }

    var entries: List<TopEntry> = emptyList()
        private set
    var parsedRevision = -1L
        private set
    private var items: List<TopEntry> = emptyList()
    private var gapIndex = -1
    private var definitions: String? = null
    private var nextId = 0L

    private val leaves = ArrayList<Leaf>()

    // The header cells of the tables, whose arrows sort them.
    private val heads = ArrayList<Leaf>()
    private var sorted: List<Leaf>? = null
    private var sortedFor = -1L

    var focused by mutableStateOf(false)
    var blink by mutableIntStateOf(0)

    /**
     * Whether the caret is put away (Escape): every line rendered, none showing its markup, no caret drawn, until a key,
     * a click or an edit brings it back where it was.
     */
    var away by mutableStateOf(false)

    val caretShown: Boolean get() = focused && !away && blink % 2 == 0

    /** Paragraphs a page ahead and behind are composed and laid out in the time between frames (the host's prefetch). */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val list = LazyListState(androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(aheadFraction = 1f, behindFraction = 1f))
    var root: LayoutCoordinates? = null

    /** Colour of revealed markup. */
    val markupColour: Color get() = look.foreground.copy(alpha = 0.45f)

    // Parsing.

    /**
     * Parses the changes since the last call. Only the blocks around the changed range are parsed again; blocks
     * outside it keep their nodes (shifted), so they are not rebuilt or laid out again.
     */
    fun reparse(): List<TopEntry> {
        if (!read) {
            read = true
            sectioned = editor.buffer.length > partsPast
            dirtyFrom = Int.MAX_VALUE
            dirtyTo = -1
            grown = 0
            definitionTouched = false
            reparseWhole()
            expandCarets()
            parsedRevision = editor.revision
            return entries
        }
        if (dirtyTo < 0) {
            expandCarets()
            parsedRevision = editor.revision
            return entries
        }
        // Where "]:" was typed or taken, the definitions may differ: a text read in parts tells by finding them again.
        val around = if (definitionTouched && !(sectioned && sameDefinitions())) null else reparseAround()
        dirtyFrom = Int.MAX_VALUE
        dirtyTo = -1
        grown = 0
        definitionTouched = false
        if (around == null) {
            reparseWhole()
            expandCarets()
            parsedRevision = editor.revision
            return entries
        }
        entries = around
        sorted = null
        expandCarets()
        parsedRevision = editor.revision
        return entries
    }

    // Reading in parts.

    /** The text read in parts, none of them read yet: each a [Pending] block, read once it comes near the view. */
    private fun sectionWhole(): List<TopEntry> {
        val lines = editor.buffer.snapshot()
        val starts = MarkdownSections.starts(lines, partLines)
        definitions = readDefinitions()
        val buffer = editor.buffer
        val next = ArrayList<TopEntry>(starts.size)
        for (i in starts.indices) {
            val from = buffer.offsetOf(Place(starts[i], 0))
            val lastLine = if (i + 1 < starts.size) starts[i + 1] - 1 else buffer.lineCount - 1
            val to = buffer.offsetOf(Place(lastLine, buffer.lineLength(lastLine)))
            next += TopEntry(Pending(starts[i], lastLine - starts[i] + 1, from, to - from), nextId++, null)
        }
        entries = next
        sorted = null
        return next
    }

    /** The text's definitions found again ([MarkdownSections.definitions]): whether they are those its parts are read with. */
    private fun sameDefinitions(): Boolean = readDefinitions() == definitions

    private fun readDefinitions(): String = MarkdownSections.definitions(editor.buffer.snapshot()) { paragraph -> definitionsOf(Markdown.parse(paragraph), paragraph) }

    /** Reads the parts holding a caret, so what the keys do there finds its blocks. */
    private fun expandCarets() {
        if (!sectioned) return
        val buffer = editor.buffer
        for (selection in editor.selections) {
            val offset = buffer.offsetOf(selection.caret)
            val index = firstEndingAtOrAfter(entries, offset)
            if (index < orderedCount(entries) && entries[index].node is Pending) expand(index)
        }
    }

    /**
     * Reads the parts among entries [first] to [last] (and [AROUND] either side) not yet read, and lets go of the blocks
     * of parts read far from there, past [KEPT] blocks, so a huge text holds only what is near the view.
     */
    fun expandAround(first: Int, last: Int) {
        if (!sectioned || entries.isEmpty()) return
        val from = (first - AROUND).coerceAtLeast(0)
        val to = (last + AROUND).coerceAtMost(entries.lastIndex)
        var changed = false
        var i = from
        var end = to
        while (i <= end && i < entries.size) {
            if (entries[i].node is Pending) {
                val before = entries.size
                expand(i)
                end += entries.size - before
                changed = true
            }
            i++
        }
        if (collapseFarFrom(from, end)) changed = true
        if (changed) expansions++
    }

    /** Entries [first] to [last] are in view: their parts are read ([expandAround]), and spelling reads the lines they hold. */
    fun inSight(first: Int, last: Int) {
        val shown = items
        // Items count the blank line's paragraph the caret is on ([itemsWith]); entries do not.
        fun entryOf(item: Int) = if (gapIndex in 0 until item) item - 1 else item
        if (shown.isNotEmpty()) spellingSees(shown, first, last)
        expandAround(entryOf(first), entryOf(last))
    }

    private fun spellingSees(shown: List<TopEntry>, first: Int, last: Int) {
        val a = shown[first.coerceIn(0, shown.lastIndex)]
        val b = shown[last.coerceIn(0, shown.lastIndex)]
        val buffer = editor.buffer
        val from = ((a.from ?: 0) + a.shift).coerceIn(0, buffer.length)
        val to = ((b.to ?: 0) + b.shift).coerceIn(0, buffer.length)
        editor.shown(buffer.placeOf(from).line, buffer.placeOf(to).line)
    }

    /** Reads part [index] ([Pending]) with the text's definitions, its first block keeping its key so the view stays put. */
    private fun expand(index: Int) {
        val entry = entries[index]
        val from = (entry.from ?: return) + entry.shift
        val links = definitions.orEmpty().let { if (it.isEmpty()) it else it + "\n" }
        val shift = from - links.length
        // A fence left open at the part's end goes on into what follows, as the whole would read it: read with it.
        var last = index
        while (true) {
            val to = (entries[last].to ?: return) + entries[last].shift
            val region = text.subSequence(from, to).toString()
            val blocks = topBlocks(Markdown.parse(links + region)).filter { block -> (startOf(block) ?: 0) >= links.length && block !is Footnotes }
            val end = blocks.lastOrNull()
            if (end is FencedCodeBlock && end.closingFenceLength == null && last < entries.lastIndex && last - index < MERGED) {
                last++
                continue
            }
            val read = blocks.mapIndexed { i, block ->
                TopEntry(block, if (i == 0) entry.id else nextId++, region.substring((startOf(block) ?: 0) - links.length, (endOf(block) ?: 0) - links.length)).also { it.shift = shift }
            }
            entries = replaceEntries(index, last + 1, read)
            sorted = null
            return
        }
    }

    /**
     * Whether the text can be read apart before entry [index], as a part is: the text's start, or a blank line before
     * it at the first column, with no list above, which would go on past it.
     */
    private fun cutsBefore(index: Int): Boolean {
        if (index == 0) return true
        val previous = entries[index - 1].node
        if (previous is ditto.commonmark.node.ListBlock) return false
        var i = (entries[index].from ?: return false) + entries[index].shift - 1
        if (i < 0 || text[i] != '\n') return false
        i--
        while (i >= 0 && (text[i] == ' ' || text[i] == '\t')) i--
        return i < 0 || text[i] == '\n'
    }

    /**
     * Puts the blocks read of parts outside [from] to [to] back as parts not read, where more than [KEPT] are held: each
     * run of them between parts not read that starts afresh (a blank line before, no list above), one part again.
     */
    private fun collapseFarFrom(from: Int, to: Int): Boolean {
        if (entries.count { it.node !is Pending } <= keep) return false
        val buffer = editor.buffer
        val carets = editor.selections.map { buffer.offsetOf(it.caret) }
        val n = entries.size
        fun start(k: Int) = (entries[k].from ?: 0) + entries[k].shift
        fun end(k: Int) = (entries[k].to ?: 0) + entries[k].shift
        // A caret on the block, or on the blank lines after it, keeps it read.
        fun holdsCaret(k: Int): Boolean {
            val until = if (k + 1 < n) start(k + 1) else buffer.length + 1
            return carets.any { it >= start(k) && it < until }
        }
        fun kept(k: Int) = entries[k].node is Pending || k in from..to || holdsCaret(k)
        val next = ArrayList<TopEntry>(n)
        var collapsed = false
        var i = 0
        while (i < n) {
            if (kept(i) || !cutsBefore(i)) {
                next += entries[i]
                i++
                continue
            }
            var j = i
            while (j + 1 < n && !kept(j + 1)) j++
            // The run ends where the text can be read apart after it.
            var k = j
            while (k >= i && k + 1 < n && !cutsBefore(k + 1)) k--
            if (k >= i) {
                val firstLine = buffer.placeOf(start(i)).line
                val lastLine = buffer.placeOf(end(k)).line
                next += TopEntry(Pending(firstLine, lastLine - firstLine + 1, start(i), end(k) - start(i)), entries[i].id, null)
                collapsed = true
            }
            for (m in maxOf(k + 1, i)..j) next += entries[m]
            i = j + 1
        }
        if (!collapsed) return false
        // Runs of parts not read side by side stay apart: each is read where it comes near.
        entries = next
        sorted = null
        return true
    }

    /**
     * Parses only the top-level blocks the changed range touches, plus one block either side, widened until both
     * ends sit at a blank line, with the document's link definitions prepended. Extends past a trailing list, unclosed
     * fence or HTML block, which can continue into the next block. Returns null when a full parse is needed:
     * footnotes exist, or a link definition may have changed.
     */
    private fun reparseAround(): List<TopEntry>? {
        if (entries.isEmpty() || definitions == null || entries.last().node is Footnotes) return null
        val text = text
        val delta = grown
        val oldLength = text.length - delta
        val changeFrom = dirtyFrom
        val oldEnd = dirtyTo - delta
        // Entry ranges, in offsets before the change.
        fun from(index: Int) = (entries[index].from ?: 0) + entries[index].shift
        fun to(index: Int) = (entries[index].to ?: 0) + entries[index].shift
        // Blank line before [at] (old offset, at or before the change), or the text start.
        fun blankBefore(at: Int): Boolean {
            var i = at - 1
            if (i < 0) return true
            if (text[i] != '\n') return false
            i--
            while (i >= 0 && (text[i] == ' ' || text[i] == '\t')) i--
            return i < 0 || text[i] == '\n'
        }
        // Blank line after [at] (old offset, at or after the change's end), or the text end.
        fun blankAfter(at: Int): Boolean {
            var i = at + delta
            while (i < text.length && (text[i] == ' ' || text[i] == '\t')) i++
            if (i >= text.length) return true
            if (text[i] != '\n') return false
            i++
            while (i < text.length && (text[i] == ' ' || text[i] == '\t')) i++
            return i >= text.length || text[i] == '\n'
        }
        val first = firstEndingAtOrAfter(entries, changeFrom - 1)
        val last = firstStartingAfter(entries, oldEnd + 1) - 1
        var a = (min(first, last + 1) - 1).coerceIn(0, entries.lastIndex)
        var b = (max(last, first - 1) + 1).coerceIn(0, entries.lastIndex)
        // A part not read beside the change stays so where the text can be read apart from it ([MarkdownSections]).
        if (sectioned && a < first && a < b && entries[a].node is Pending) a++
        if (sectioned && b > last && b > a && entries[b].node is Pending) b--
        // Nor is a long paragraph beside it read again (a picture's base64 is millions of characters): a blank line parts it.
        fun long(index: Int) = entries[index].node is ditto.commonmark.node.Paragraph && to(index) - from(index) > longParagraph
        if (first <= last && a < first && long(a)) a++
        if (first <= last && b > last && long(b)) b--
        fun freshAt(at: Int) = MarkdownSections.fresh(editor.buffer.line(editor.buffer.placeOf(at).line))
        while (a > 0 && (!blankBefore(from(a)) || entries[a - 1].node is ditto.commonmark.node.ListBlock || entries[a - 1].node is Pending && !freshAt(from(a)))) a--
        if (sectioned && (first..last).any { it in entries.indices && (hasDefinition(entries[it].node) || entries[it].node is Pending) } && !sameDefinitions()) return null
        val links = definitions.orEmpty().let { if (it.isEmpty()) it else it + "\n" }
        repeat(4) {
            while (b < entries.lastIndex && !blankAfter(to(b))) b++
            val start = if (a == 0) 0 else from(a)
            val end = if (b == entries.lastIndex) oldLength else to(b)
            if (start > changeFrom || end < oldEnd) return null
            val region = text.substring(start, end + delta)
            if (!sectioned && ("]:" in region || (a..b).any { hasDefinition(entries[it].node) })) return null
            val document = Markdown.parse(links + region)
            val blocks = topBlocks(document).filter { block -> (startOf(block) ?: 0) >= links.length && block !is Footnotes }
            // A section's tag without its other pairs with one beyond these blocks, or did.
            if (!sectioned && blocks.any { it is HtmlBlock && DetailsReader.depth(it.literal) != 0 }) return null
            val lastBlock = blocks.lastOrNull()
            val unclosed = lastBlock is FencedCodeBlock && lastBlock.closingFenceLength == null
            // Before a part not read, only an unclosed fence goes on: the part starts where nothing else does.
            val open = unclosed || (lastBlock is ditto.commonmark.node.ListBlock || lastBlock is HtmlBlock || lastBlock is HtmlTable) && !(sectioned && entries.getOrNull(b + 1)?.node is Pending)
            if (open && b < entries.lastIndex) {
                b++
                return@repeat
            }
            val shift = start - links.length
            // As many blocks as there were are the same ones, edited: each stays in its place, with what its lines keep.
            val same = blocks.size == b - a + 1
            val read = blocks.mapIndexed { i, block -> TopEntry(block, if (same) entries[a + i].id else nextId++, text.substring((startOf(block) ?: 0) + shift, (endOf(block) ?: 0) + shift)).also { it.shift = shift } }
            for (index in b + 1..entries.lastIndex) entries[index].shift += delta
            return replaceEntries(a, b + 1, read)
        }
        return null
    }

    /** How many times the whole text was parsed (for tests). */
    internal var wholeReadings = 0
        private set

    /** Parses the whole text. Blocks whose text is unchanged keep their entry (and nodes), with a new shift. */
    private fun reparseWhole(): List<TopEntry> {
        wholeReadings++
        if (sectioned) return sectionWhole()
        val text = editor.text
        val document = Markdown.parse(text)
        val blocks = topBlocks(document)
        val defined = definitionsOf(document, text)
        val pool = HashMap<String, ArrayDeque<TopEntry>>()
        if (defined == definitions) for (entry in entries) entry.key?.let { pool.getOrPut(it) { ArrayDeque() }.addLast(entry) }
        val next = blocks.map { block ->
            val from = startOf(block)
            val to = endOf(block)
            val key = if (block is Footnotes || from == null || to == null) null else text.substring(from, to)
            val kept = key?.let { pool[it]?.removeFirstOrNull() }
            if (kept != null) kept.also { it.shift = from!! - it.from!! } else TopEntry(block, nextId++, key)
        }
        entries = next
        definitions = defined
        sorted = null
        return next
    }

    /** The document's link and footnote definitions; every block's parse depends on them. */
    private fun definitionsOf(document: Node, text: String): String = buildString {
        fun visit(node: Node) {
            var child = node.firstChild
            while (child != null) {
                if (child is LinkReferenceDefinition || child is FootnoteDefinition) {
                    val from = startOf(child)
                    val to = endOf(child)
                    if (from != null && to != null) append(text, from, if (child is FootnoteDefinition) min(to, from + 64) else to).append('\n')
                } else if (child is Block) visit(child)
                child = child.next
            }
        }
        visit(document)
    }

    /** Whether [node] is or contains a link definition. */
    private fun hasDefinition(node: Node): Boolean {
        if (node is LinkReferenceDefinition) return true
        var child = node.firstChild
        while (child != null) {
            if (child is Block && hasDefinition(child)) return true
            child = child.next
        }
        return false
    }

    /** Number of source-ordered entries before any trailing synthetic [Footnotes] block. */
    private fun orderedCount(list: List<TopEntry>): Int =
        if (list.isNotEmpty() && list.last().node is Footnotes) list.size - 1 else list.size

    /** First index in [list]'s source-ordered prefix whose end offset is `>= offset`, or [orderedCount]. */
    private fun firstEndingAtOrAfter(list: List<TopEntry>, offset: Int): Int {
        val count = orderedCount(list)
        var low = 0
        var high = count
        while (low < high) {
            val mid = (low + high) ushr 1
            val entry = list[mid]
            val to = entry.to?.let { it + entry.shift } ?: return linearEndingAtOrAfter(list, count, offset)
            if (to < offset) low = mid + 1 else high = mid
        }
        return low
    }

    private fun linearEndingAtOrAfter(list: List<TopEntry>, count: Int, offset: Int): Int {
        for (i in 0 until count) {
            val to = (list[i].to ?: continue) + list[i].shift
            if (to >= offset) return i
        }
        return count
    }

    /** First index in [list]'s source-ordered prefix whose start offset is `> offset`, or [orderedCount]. */
    private fun firstStartingAfter(list: List<TopEntry>, offset: Int): Int {
        val count = orderedCount(list)
        var low = 0
        var high = count
        while (low < high) {
            val mid = (low + high) ushr 1
            val entry = list[mid]
            val from = entry.from?.let { it + entry.shift } ?: return linearStartingAfter(list, count, offset)
            if (from <= offset) low = mid + 1 else high = mid
        }
        return low
    }

    private fun linearStartingAfter(list: List<TopEntry>, count: Int, offset: Int): Int {
        for (i in 0 until count) {
            val from = (list[i].from ?: continue) + list[i].shift
            if (from > offset) return i
        }
        return count
    }

    /** The blank line between top-level blocks the primary caret is on, if any. */
    fun gapAt(): GapAt? {
        val buffer = editor.buffer
        val caret = editor.primary.caret
        if (away || editor.selections.size != 1 || !editor.primary.empty) return null
        if (buffer.line(caret.line).isNotBlank()) return null
        val offset = buffer.offsetOf(caret)
        val count = orderedCount(entries)
        val i = firstEndingAtOrAfter(entries, offset)
        if (i > 0) {
            val prev = entries[i - 1]
            val prevTo = prev.to?.let { it + prev.shift }
            if (prevTo != null && offset == prevTo + 1 && trailingParagraph(prev.node)?.let { pendingHardBreak(it, prev.shift) } == true) return null
        }
        if (i < count) {
            val cur = entries[i]
            val from = cur.from?.let { it + cur.shift }
            val to = cur.to?.let { it + cur.shift }
            if (from != null && to != null && offset in from..to) return null
        }
        val start = buffer.offsetOf(Place(caret.line, 0))
        return GapAt(i, caret.line, start, buffer.lineLength(caret.line))
    }

    private fun replaceEntries(from: Int, toExclusive: Int, replacement: List<TopEntry>): List<TopEntry> {
        val out = ArrayList<TopEntry>(from + replacement.size + (entries.size - toExclusive))
        for (i in 0 until from) out += entries[i]
        out.addAll(replacement)
        for (i in toExclusive until entries.size) out += entries[i]
        return out
    }

    /** [entries] plus the blank-line paragraph for [gap]. */
    fun itemsWith(gap: GapAt?): List<TopEntry> {
        gapIndex = gap?.index ?: -1
        items = if (gap == null) entries else GapList(entries, gap.index, TopEntry(Gap(gap.line, gap.offset, gap.length), GAP_ID, null))
        sorted = null
        return items
    }

    // Markup reveal.

    private fun caretsAt(shift: Int): IntArray {
        if (away) return IntArray(0)
        val buffer = editor.buffer
        return IntArray(editor.selections.size) { buffer.offsetOf(editor.selections[it].caret) - shift }
    }

    /**
     * Nodes in [node] (inclusive) whose source range contains a caret, edges included; their markup is shown. [shift]
     * converts node offsets to current offsets. `<kbd>` and `</kbd>` are revealed as a pair.
     */
    fun revealedIn(node: Node, shift: Int): Set<Node> {
        val carets = caretsAt(shift)
        val from = startOf(node) ?: return emptySet()
        val to = endOf(node) ?: return emptySet()
        if (carets.none { it in from..to }) return emptySet()
        val out = HashSet<Node>()
        fun visit(n: Node) {
            val s = if (n is HardLineBreak || n is SoftLineBreak) endOf(n.previous) else startOf(n)
            val rawE = if (n is HardLineBreak || n is SoftLineBreak) startOf(n.next) else endOf(n)
            // A hard break's `\` or trailing spaces live on the previous line; stop at `\n` so a caret on the next
            // line does not uncover markup on the line above.
            val e = if (n is HardLineBreak && s != null && rawE != null) {
                (s until rawE).firstOrNull { text.getOrNull(it + shift) == '\n' } ?: s
            } else rawE
            if (s != null && e != null && carets.any { it in s..e }) out += n
            val paired = if (n is HtmlInline) listOf("kbd", "u").firstOrNull { n.literal.lowercase().let { tag -> tag == "<$it>" || tag.startsWith("<$it ") } } else null
            if (n is HtmlInline && paired != null) {
                var close = n.next
                while (close != null && !(close is HtmlInline && close.literal.lowercase() == "</$paired>")) close = close.next
                val end = endOf(close)
                if (close != null && s != null && end != null && carets.any { it in s..end }) {
                    out += n
                    out += close
                }
            }
            var child = n.firstChild
            while (child != null) {
                visit(child)
                child = child.next
            }
        }
        visit(node)
        return out
    }

    /** Deepest trailing [Paragraph] inside [node], or null if [node] ends in another block. */
    private fun trailingParagraph(node: Node): Paragraph? {
        var cur: Node? = node
        while (cur != null && cur !is Paragraph) cur = cur.lastChild
        return cur
    }

    /**
     * Whether [node] is a paragraph ending with an unescaped `\` followed by `\n` with a caret on that empty next line
     * (e.g. just after Shift+Enter). CommonMark parses a trailing `\` before a blank line as literal text until the next
     * line has content; rendering it as an in-progress hard break avoids flashing a literal `\` and a paragraph gap.
     */
    fun pendingHardBreak(node: Node, shift: Int): Boolean {
        if (node !is Paragraph) return false
        val last = node.lastChild as? TextNode ?: return false
        if (!last.literal.endsWith('\\')) return false
        val to = endOf(node) ?: return false
        val rawTo = to + shift
        if (rawTo <= 0 || rawTo >= text.length || text[rawTo] != '\n') return false
        var slashes = 0
        var k = rawTo - 1
        while (k >= 0 && text[k] == '\\') {
            slashes++
            k--
        }
        if (slashes % 2 == 0) return false
        val afterNl = rawTo + 1
        if (afterNl < text.length && text[afterNl] != '\n') return false
        return caretsAt(shift).any { it == to + 1 }
    }

    /** The furthest caret raw offset inside [from]..[limit], or [from] if none lies past [from]. */
    fun caretLimitIn(from: Int, limit: Int, shift: Int): Int {
        if (limit <= from) return from
        val carets = caretsAt(shift)
        var maxAt = from
        for (c in carets) if (c in (from + 1)..limit && c > maxAt) maxAt = c
        return maxAt
    }

    /** Whether [item]'s list marker (`- `, `1. `, `- [ ] `) is shown as editable text: a caret is in it (or on an empty item). */
    fun markerRevealed(item: ListItem, shift: Int): Boolean {
        val carets = caretsAt(shift)
        if (carets.isEmpty()) return false
        val from = startOf(item) ?: return false
        val first = generateSequence(item.firstChild) { it.next }.firstOrNull { it !is ditto.commonmark.ext.task.list.items.TaskListItemMarker }
        if (first == null) {
            val to = endOf(item) ?: from
            return carets.any { it in from..to }
        }
        val contentStart = itemContentStart(item, first, Shifted(text, shift)) ?: return false
        return carets.any { it in from until contentStart }
    }

    /** Whether a non-text block shows its source: a caret is in it (for a table: outside every cell). */
    fun showsSource(node: Node, shift: Int): Boolean {
        val carets = caretsAt(shift)
        val from = startOf(node) ?: return false
        val to = endOf(node) ?: return false
        val inside = carets.filter { it in from..to }
        if (inside.isEmpty()) return false
        // An HTML table's Markdown is edited in place; its HTML shows as source.
        if (node is HtmlTable) {
            val blocks = node.members.filter { it !is HtmlBlock }
            return inside.any { caret -> blocks.none { block -> caret in (startOf(block) ?: -1)..(endOf(block) ?: -2) } }
        }
        if (node !is TableBlock) return true
        val cells = ArrayList<Node>()
        fun collect(n: Node) {
            if (n is TableCell) cells += n
            var child = n.firstChild
            while (child != null) {
                collect(child)
                child = child.next
            }
        }
        collect(node)
        // A caret inside any cell (including padding spaces of empty or trimmed cells) stays in the rendered grid;
        // only the delimiter row or offsets outside every cell show raw table source.
        return inside.any { caret ->
            cells.none { cell ->
                val s = startOf(cell) ?: return@none false
                val e = endOf(cell) ?: return@none false
                caret in s..e
            }
        }
    }

    /**
     * Where a caret is on an empty line of [quote], a quote (its `>` and no more) or a collapsible section, in none of its blocks and after an alert's
     * marker, as an offset of the node's; null where none is.
     */
    fun emptyLineIn(quote: Node, shift: Int): Int? {
        val from = (quote.firstChild as? AlertTitle)?.let { endOf(it) } ?: startOf(quote) ?: return null
        val to = endOf(quote) ?: return null
        return caretsAt(shift).firstOrNull { caret ->
            if (caret !in from..to || generateSequence(quote.firstChild) { it.next }.any { caret in (startOf(it) ?: -1)..(endOf(it) ?: -2) }) return@firstOrNull false
            val line = editor.buffer.line(editor.buffer.placeOf(caret + shift).line)
            line.all { it == '>' || it == ' ' || it == '\t' }
        }
    }

    /** Toggles [item]'s task box between `[ ]` and `[x]`. */
    fun toggleTask(item: Node, shift: Int) {
        val paragraph = generateSequence(item.firstChild) { it.next }.firstOrNull { it is Paragraph } ?: return
        val box = (startOf(paragraph) ?: return) + shift + 1
        if (box >= text.length) return
        val buffer = editor.buffer
        val at = buffer.placeOf(box)
        val ticked = text[box] != ' '
        editor.change(EditKind.TASK, listOf(CodeEditor.Replacement(at, buffer.placeOf(box + 1), if (ticked) " " else "x")), editor.selections)
    }

    // Registered leaves.

    fun register(leaf: Leaf) {
        leaves += leaf
        if (TablesShown.sorts(leaf.node)) heads += leaf
        sorted = null
    }

    fun unregister(leaf: Leaf) {
        leaves -= leaf
        if (leaf.node is TableCell) heads -= leaf
        sorted = null
    }

    /** Registered leaves in text order. */
    private fun ordered(): List<Leaf> {
        val cached = sorted
        if (cached != null && sortedFor == editor.revision) return cached
        return leaves.sortedBy { it.start }.also {
            sorted = it
            sortedFor = editor.revision
        }
    }

    /**
     * The leaf that draws a caret at [offset]: the leaf containing it, else (hidden markup such as a list marker or a
     * table bar) the next leaf, else the previous one; null in a table's row that another page shows.
     */
    fun ownerOf(offset: Int): Leaf? {
        val leaves = ordered()
        if (leaves.isEmpty()) return null
        var low = 0
        var high = leaves.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (leaves[mid].start <= offset) {
                found = mid
                low = mid + 1
            } else high = mid - 1
        }
        if (found >= 0 && offset <= leaves[found].end) return leaves[found]
        // Spaces typed at a line's end lie past its leaf (the parser trims them): the caret is still at that line's end.
        if (found >= 0 && onlyBlanks(leaves[found].end, offset)) return leaves[found]
        // In a table's row that another page shows, no leaf draws it.
        if (tables.hiding(offset) != null) return null
        return leaves.getOrNull(found + 1) ?: leaves.getOrNull(found)
    }

    /** Whether the text from [from] up to [to] is spaces and tabs alone, with no line break between. */
    private fun onlyBlanks(from: Int, to: Int): Boolean {
        if (from < 0 || to > text.length) return false
        for (i in from until to) if (text[i] != ' ' && text[i] != '\t') return false
        return true
    }

    // Geometry.

    /** Converts [leaf]-local [local] to view coordinates. */
    private fun inView(leaf: Leaf, local: Offset): Offset? {
        val root = root ?: return null
        val coordinates = leaf.coordinates?.takeIf { it.isAttached } ?: return null
        return root.localPositionOf(coordinates, local)
    }

    /** Where the caret at [place] is drawn, in the view's pixels; far above it where its block is not composed. */
    fun caretRect(place: Place): androidx.compose.ui.geometry.Rect {
        val offset = editor.buffer.offsetOf(place)
        val leaf = ownerOf(offset)?.takeIf { it.attached } ?: return androidx.compose.ui.geometry.Rect(0f, -1e6f, 0f, -1e6f)
        val box = leaf.hits.caret(leaf.toDisplay(offset).coerceIn(0, leaf.length), max(1f, density))
        val top = inView(leaf, box.topLeft) ?: return androidx.compose.ui.geometry.Rect(0f, -1e6f, 0f, -1e6f)
        return androidx.compose.ui.geometry.Rect(top.x, top.y, top.x + box.width, top.y + box.height)
    }

    /** The text place at a view point: in the leaf under it, or the nearest leaf. */
    fun placeAt(point: Offset): Place? {
        val root = root ?: return null
        var best: Leaf? = null
        var bestLocal = Offset.Zero
        var bestDistance = Float.MAX_VALUE
        for (leaf in ordered()) {
            val coordinates = leaf.coordinates?.takeIf { it.isAttached } ?: continue
            val local = coordinates.localPositionOf(root, point)
            val size = coordinates.size
            val dy = if (local.y < 0) -local.y else if (local.y > size.height) local.y - size.height else 0f
            val dx = if (local.x < 0) -local.x else if (local.x > size.width) local.x - size.width else 0f
            // Vertical distance weighs more, so a point beside a block picks that block.
            val distance = dy * 4f + dx
            if (distance < bestDistance) {
                best = leaf
                bestLocal = local
                bestDistance = distance
            }
        }
        val leaf = best ?: return null
        return editor.buffer.placeOf(leaf.toSource(leaf.hits.offsetAt(bestLocal)))
    }

    /** The link destination at a view point, if any. */
    private fun linkAt(point: Offset): String? = linkSpanAt(point)?.second?.destination

    /** The leaf and link at a view point, if any: on the link's text itself, not past its line's end. */
    private fun linkSpanAt(point: Offset): Pair<Leaf, LinkSpan>? {
        val root = root ?: return null
        for (leaf in ordered()) {
            val coordinates = leaf.coordinates?.takeIf { it.isAttached } ?: continue
            val local = coordinates.localPositionOf(root, point)
            if (local.y < 0 || local.y > coordinates.size.height || local.x < 0 || local.x > coordinates.size.width) continue
            if (leaf.links.isEmpty()) return null
            val display = leaf.hits.offsetAt(local)
            val link = leaf.links.firstOrNull { display >= it.start && display < it.end } ?: return null
            return if (leaf.hits.boxes(link.start, link.end).any { it.contains(local) }) leaf to link else null
        }
        return null
    }

    // Ctrl held over a link: it shows as one, with the hand, as a name a Ctrl+click goes from does in a code view.

    /** The link Ctrl and the pointer are on, which its leaf underlines; null for none. */
    var hoveredLink by mutableStateOf<Pair<Leaf, LinkSpan>?>(null)
        private set

    /** The pointer over the view: the hand on a link while Ctrl is held, else the I-beam. */
    var pointerIcon by mutableStateOf(PointerIcon.Text)
        private set

    // Where the pointer last was over the view, and whether Ctrl was held, so Ctrl pressed or let go there shows or
    // takes away the link without the pointer moving.
    private var pointerAt: Offset? = null
    private var ctrlHeld = false

    /** Clears held link-modifier state when focus leaves the view or window, or after following a link. */
    fun clearCtrl() {
        if (!ctrlHeld && hoveredLink == null && pointerIcon == PointerIcon.Text) return
        ctrlHeld = false
        hovering(pointerAt)
    }

    /** Hears Ctrl (or Cmd on macOS) pressed or let go, so the link under the pointer shows as one or stops. */
    fun ctrlKey(event: KeyEvent) {
        val isLinkModifier = event.key == Key.CtrlLeft || event.key == Key.CtrlRight ||
            (ditto.ide.Disk.mac && (event.key == Key.MetaLeft || event.key == Key.MetaRight))
        if (!isLinkModifier) return
        val held = event.type == KeyEventType.KeyDown
        if (held == ctrlHeld) return
        ctrlHeld = held
        hovering(pointerAt)
    }

    /** The header cell at a view point, its padding too, and whether the point is on its arrow, at its right. */
    private fun headAt(point: Offset): Pair<Leaf, Boolean>? {
        if (heads.isEmpty()) return null
        val root = root ?: return null
        val info = list.layoutInfo
        // Only the block under the point is asked: its heads are few.
        val item = info.visibleItemsInfo.firstOrNull { (point.y - info.beforeContentPadding).let { y -> y >= it.offset && y < it.offset + it.size } } ?: return null
        val entry = items.getOrNull(item.index) ?: return null
        val padX = CELL_X * density
        val padY = CELL_Y * density
        for (leaf in heads) {
            if (leaf.block.entry !== entry) continue
            val coordinates = leaf.coordinates?.takeIf { it.isAttached } ?: continue
            val local = coordinates.localPositionOf(root, point)
            if (local.y < -padY || local.y > coordinates.size.height + padY || local.x < -padX || local.x > coordinates.size.width + padX) continue
            return leaf to (local.x >= coordinates.size.width)
        }
        return null
    }

    /** The pointer at [point] (null: gone from the view): what it looks like there, and the link it shows. */
    private fun hovering(point: Offset?) {
        pointerAt = point
        if (assist != null || problem != null) problem = point?.let(::placeAt)?.let { assist?.problemAt(it) }
        val link = if (ctrlHeld && point != null) linkSpanAt(point) else null
        if (link?.first !== hoveredLink?.first || link?.second !== hoveredLink?.second) hoveredLink = link
        val head = point?.let(::headAt)
        tables.hovered = head?.first?.node
        tables.onArrow = head?.second == true
        pointerIcon = if (link != null || tables.onArrow) PointerIcon.Hand else PointerIcon.Text
    }

    /** Follows [link]: a footnote's reference and its back-link put the caret at each other; any other is [onLink]'s. */
    private fun follow(link: String) {
        clearCtrl()
        val (index, node) = footnoteTarget(items.map { it.node }, link) ?: return onLink(link)
        val offset = (startOf(node) ?: return) + items[index].shift
        editor.selectOne(editor.buffer.placeOf(offset))
        reveal()
    }

    /** Index in [items] of the block containing [offset], or the next one. */
    private fun itemIndexOf(offset: Int): Int {
        val i = firstEndingAtOrAfter(items, offset)
        return if (i < items.size) i else items.lastIndex
    }

    /** Guards against re-entrant [LazyListState.dispatchRawDelta] when subcomposition advances the global snapshot mid-scroll. */
    private var scrolling = false

    private fun scrollDelta(dy: Float) {
        scrollDeltaConsumed(dy)
    }

    private fun scrollDeltaConsumed(dy: Float): Float {
        if (scrolling || dy == 0f) return 0f
        scrolling = true
        return try {
            list.dispatchRawDelta(dy)
        } finally {
            scrolling = false
        }
    }

    /**
     * Scrolls so the primary caret is at least a line inside the view; scrolls to its block first if not composed.
     * When [immediate] is true (before the next frame, with unchanged text), avoids jump-scrolling a block that is
     * already visible whose leaf has not yet composed (e.g. a blank-line [Gap] or an opening section).
     */
    fun reveal(immediate: Boolean = false) {
        if (scrolling) return
        val buffer = editor.buffer
        val offset = buffer.offsetOf(editor.primary.caret)
        val index = itemIndexOf(offset)
        if (index < 0) return
        tables.hiding(offset)?.let { table ->
            table.turnTo(offset)
            if (!immediate) scope.launch {
                // Its page is composed in the next frame, and laid out by the one after.
                repeat(2) { withFrameNanos { } }
                reveal()
            }
            return
        }
        val visible = list.layoutInfo.visibleItemsInfo
        val leaf = ownerOf(offset)
        val view = root?.size?.height?.toFloat() ?: return
        val inView = visible.any { it.index == index }
        if (!inView || leaf == null || !leaf.attached) {
            if (immediate && inView) return
            list.requestScrollToItem(index)
            if (!immediate) scope.launch {
                withFrameNanos { }
                reveal()
            }
            return
        }
        val box = leaf.hits.caret(leaf.toDisplay(offset).coerceIn(0, leaf.length), 1f)
        val top = inView(leaf, box.topLeft)?.y ?: return
        val bottom = top + box.height
        val margin = lineHeight
        if (top < margin) scrollDelta(top - margin)
        else if (bottom > view - margin) scrollDelta(bottom - view + margin)
        if (!immediate && leaf.node is TableCell) scope.launch {
            leaf.bringer.bringIntoView(androidx.compose.ui.geometry.Rect(box.left - margin, box.top, box.right + margin, box.bottom))
        }
    }

    // KeyView.

    override val lineHeight: Float get() = look.lineHeight * density
    override val linesInSight: Int get() = max(1, ((root?.size?.height ?: 0) / lineHeight).toInt())

    override fun scrollBy(dx: Float, dy: Float) {
        scrollDelta(dy)
    }

    override fun command(editor: CodeEditor, id: String): Boolean {
        if (editor !== this.editor) return false
        return when (id) {
            "page-down" -> page(down = true, extend = false)
            "page-up" -> page(down = false, extend = false)
            "select-page-down" -> page(down = true, extend = true)
            "select-page-up" -> page(down = false, extend = true)
            else -> LiveKeys.command(this, id)
        }
    }

    /**
     * Scrolls one viewport height first so the target page's leaves are composed and placed, then places the caret at
     * the corresponding height in the new viewport (avoiding stepping past uncomposed items and avoiding double-scrolls).
     */
    private fun page(down: Boolean, extend: Boolean): Boolean {
        if (editor.selections.size != 1) return false
        val viewHeight = root?.size?.height?.toFloat()?.takeIf { it > 0f } ?: return false
        val buffer = editor.buffer
        val selection = editor.primary
        val caret = if (!extend && !selection.empty) (if (!down) selection.start else selection.end) else selection.caret
        val offset = buffer.offsetOf(caret)
        if (tables.hiding(offset) != null) return false
        val goal = if (selection.goal >= 0 && selection == pageGoalSelection) selection.goal else xOf(buffer, caret)
        val caretBox = caretRect(caret)
        val margin = lineHeight * 0.5f
        val caretY = if (caretBox.top > -1e5f) (caretBox.top + caretBox.bottom) * 0.5f else if (down) margin else viewHeight - margin
        val dy = linesInSight * lineHeight * if (down) 1f else -1f
        val consumed = scrollDeltaConsumed(dy)
        val target = if (abs(consumed) < 0.5f) {
            if (down) buffer.end else Place.START
        } else {
            val targetY = (caretY + (dy - consumed)).coerceIn(margin, (viewHeight - margin).coerceAtLeast(margin))
            val hit = placeAt(Offset(goal.toFloat(), targetY))
            when {
                hit != null && (if (down) hit > caret else hit < caret) -> hit
                abs(consumed) < abs(dy) * 0.5f -> if (down) buffer.end else Place.START
                else -> step(buffer, caret, linesInSight * if (down) 1 else -1, goal)
            }
        }
        val nextSelection = if (extend) Selection(selection.anchor, target, goal) else Selection(target, target, goal)
        pageGoalSelection = nextSelection
        editor.select(listOf(nextSelection), 0)
        return true
    }

    private var pageGoalSelection: Selection? = null

    // RowMoves.

    /** A rendered line of a leaf, in view coordinates. */
    private class Row(val leaf: Leaf, val line: Int, val top: Float, val bottom: Float, val left: Float, val right: Float)

    private fun rows(): List<Row> {
        val root = root ?: return emptyList()
        val out = ArrayList<Row>()
        for (leaf in ordered()) {
            val hits = leaf.hits
            if (hits.lineCount <= 0) continue
            val coordinates = leaf.coordinates?.takeIf { it.isAttached } ?: continue
            val origin = root.localPositionOf(coordinates, Offset.Zero)
            val left = origin.x
            val right = left + coordinates.size.width
            for (line in 0 until hits.lineCount) {
                out += Row(leaf, line, origin.y + hits.tops[line], origin.y + hits.bottoms[line], left, right)
            }
        }
        out.sortWith(compareBy<Row> { it.top }.thenBy { it.left })
        return out
    }

    /** The leaf drawing [place] and the display offset there. */
    private fun locate(buffer: TextBuffer, place: Place): Pair<Leaf, Int>? {
        val offset = buffer.offsetOf(place)
        val leaf = ownerOf(offset)?.takeIf { it.attached } ?: return null
        return leaf to leaf.toDisplay(offset).coerceIn(0, leaf.length)
    }

    override fun xOf(buffer: TextBuffer, place: Place): Int {
        val (leaf, display) = locate(buffer, place) ?: return 0
        return inView(leaf, Offset(leaf.hits.x(display), 0f))?.x?.roundToInt() ?: 0
    }

    override fun step(buffer: TextBuffer, place: Place, rows: Int, x: Int): Place {
        val offset = buffer.offsetOf(place)
        tables.hiding(offset)?.let { table -> return buffer.placeOf(table.rowsFrom(offset, if (rows > 0) 1 else -1) ?: table.rowsFrom(offset, 0) ?: offset) }
        val (leaf, display) = locate(buffer, place) ?: return LineRows(buffer).step(buffer, place, rows, 0)
        val all = rows()
        var current = all.firstOrNull { it.leaf === leaf && it.line == leaf.hits.lineOf(display) } ?: return LineRows(buffer).step(buffer, place, rows, 0)
        val down = rows > 0
        repeat(abs(rows)) {
            val threshold = if (down) current.bottom - 0.5f else current.top + 0.5f
            var hasSameLeaf = false
            var edge = if (down) Float.POSITIVE_INFINITY else Float.NEGATIVE_INFINITY
            var foundAny = false
            for (r in all) {
                val matches = if (down) r.top >= threshold else r.bottom <= threshold
                if (!matches) continue
                foundAny = true
                if (r.leaf === current.leaf) hasSameLeaf = true
                if (down) {
                    if (r.top < edge) edge = r.top
                } else {
                    if (r.bottom > edge) edge = r.bottom
                }
            }
            // From the last row a page of a table shows, or its first, to the next page or the one before.
            val over = tables.holding(current.leaf.node)?.overThePage(current.leaf.node, down)
            if (over != null && !hasSameLeaf) return buffer.placeOf(over)
            if (!foundAny) {
                // No rendered row further: go to the text's end or start, or step one source line if blocks beyond
                // are not composed.
                val past = if (down) buffer.lineCount - 1 > buffer.placeOf(current.leaf.end).line else buffer.placeOf(current.leaf.start).line > 0
                return if (!past) (if (down) buffer.end else Place.START) else LineRows(buffer).step(buffer, buffer.placeOf(if (down) current.leaf.end else current.leaf.start), if (down) 1 else -1, 0)
            }
            var best: Row? = null
            var bestDist = Float.POSITIVE_INFINITY
            for (r in all) {
                val matches = if (down) r.top >= threshold && r.top <= edge + 1f else r.bottom <= threshold && r.bottom >= edge - 1f
                if (!matches) continue
                val dist = if (x < r.left) r.left - x else if (x > r.right) x - r.right else 0f
                if (dist < bestDist) {
                    bestDist = dist
                    best = r
                }
            }
            current = best!!
        }
        val target = current.leaf
        val local = (target.coordinates?.takeIf { it.isAttached }?.let { root?.let { r -> it.localPositionOf(r, Offset(x.toFloat(), 0f)).x } } ?: 0f)
        return buffer.placeOf(target.toSource(target.hits.offsetAt(current.line, local)))
    }

    private fun firstBlockOf(item: ListItem): Node? =
        generateSequence(item.firstChild) { it.next }.firstOrNull { it !is ditto.commonmark.ext.task.list.items.TaskListItemMarker }

    /** The innermost list item that [leaf] is the first text of and whose marker starts before [offset]: `- > text` and `1. - text` have one marker behind another. */
    private fun itemStartedBy(leaf: Leaf, offset: Int): ListItem? {
        var node = leaf.node
        while (true) {
            val parent = node.parent ?: return null
            val first = if (parent is ListItem) firstBlockOf(parent) else parent.firstChild
            if (first !== node) return null
            if (parent is ListItem && (startOf(parent) ?: return null) + leaf.block.entry.shift < offset) return parent
            node = parent
        }
    }

    /** In a table drawn as one, a change stays within its cells ([MarkdownTables.fitted]). */
    override fun fitted(buffer: TextBuffer, selection: Selection, asked: CodeEditor.Replacement, deletes: Boolean): CodeEditor.Replacement? {
        // Parse any changes not yet parsed by composition (keys can arrive between frames).
        reparse()
        val (table, shift) = blockAt(buffer.offsetOf(selection.start)) ?: return asked
        if (table !is TableBlock) return asked
        if (!selection.empty && blockAt(buffer.offsetOf(selection.end))?.first !== table) return asked
        val header = buffer.placeOf((startOf(table) ?: return asked) + shift).line
        return MarkdownTables.fitted(buffer, header, selection, asked, deletes)
    }

    override fun home(buffer: TextBuffer, place: Place): Place {
        buffer.offsetOf(place).let { offset -> tables.hiding(offset)?.rowsFrom(offset, 0) }?.let { return buffer.placeOf(it) }
        val (leaf, display) = locate(buffer, place) ?: return LineRows(buffer).home(buffer, place)
        val line = leaf.hits.lineOf(display)
        val start = leaf.toSource(leaf.hits.starts.getOrElse(line) { 0 }, after = true)
        // At the start of an item's text already: its marker's start, which shows the marker to edit.
        val offset = buffer.offsetOf(place)
        if (line == 0 && offset <= start) itemStartedBy(leaf, offset)?.let { return buffer.placeOf(startOf(it)!! + leaf.block.entry.shift) }
        return buffer.placeOf(start)
    }

    override fun end(buffer: TextBuffer, place: Place): Place {
        buffer.offsetOf(place).let { offset -> tables.hiding(offset)?.endAt(offset) }?.let { return buffer.placeOf(it) }
        val (leaf, display) = locate(buffer, place) ?: return LineRows(buffer).end(buffer, place)
        val line = leaf.hits.lineOf(display)
        var end = leaf.hits.ends.getOrElse(line) { leaf.length }
        // A row ends where the next begins, past the space or break between them, and a caret there stands on the
        // next row: the row's own end is the character before, so that End stays on its row however often it is pressed.
        val next = if (line + 1 < leaf.hits.lineCount) leaf.hits.starts[line + 1] else null
        if (next != null && end >= next) {
            end = next - 1
        }
        val to = buffer.placeOf(leaf.toSource(end))
        // Never between the two halves of one character.
        val halved = buffer.line(to.line).getOrNull(to.column)?.isLowSurrogate() == true
        return if (halved) Place(to.line, to.column - 1) else to
    }

    override fun horizontal(buffer: TextBuffer, place: Place, right: Boolean, word: Boolean): Place? {
        if (word) return null
        val offset = buffer.offsetOf(place)
        val (leaf, display) = locate(buffer, place) ?: return null
        val leaves = ordered()
        if (right) {
            // Next visible position, skipping hidden markup.
            var next = display + 1
            while (next <= leaf.length) {
                val source = leaf.toSource(next)
                if (source > offset && leaf.toDisplay(source) > display) return buffer.placeOf(source)
                next++
            }
            val table = tables.holding(leaf.node)
            table?.beside(leaf.node, right = true)?.let { return buffer.placeOf(it) }
            val after = (if (table != null) leaves.firstOrNull { it.start > table.to } else leaves.getOrNull(leaves.indexOf(leaf) + 1)) ?: return null
            return buffer.placeOf(after.toSource(0, after = true))
        } else {
            var next = display - 1
            while (next >= 0) {
                val source = leaf.toSource(next, after = true)
                if (source < offset && leaf.toDisplay(source) < display) return buffer.placeOf(source)
                next--
            }
            // At the start of a list item whose marker is hidden, step into the marker so it reveals as editable text.
            val item = itemStartedBy(leaf, offset)
            if (item != null) {
                if (item === leaf.node.parent) return buffer.placeOf(offset - 1)
                val content = firstBlockOf(item)?.let { itemContentStart(item, it, Shifted(text, leaf.block.entry.shift)) }
                if (content != null) return buffer.placeOf(minOf(offset, content + leaf.block.entry.shift) - 1)
            }
            // At the start of a section's summary, into its tags, which then show.
            val head = leaf.node.parent as? DetailsHead
            if (head != null && head.firstChild === leaf.node && offset > 0) return buffer.placeOf(offset - 1)
            val table = tables.holding(leaf.node)
            table?.beside(leaf.node, right = false)?.let { return buffer.placeOf(it) }
            val before = (if (table != null) leaves.lastOrNull { it.end < table.from } else leaves.getOrNull(leaves.indexOf(leaf) - 1)) ?: return null
            return buffer.placeOf(before.toSource(before.length))
        }
    }

    // Pointer.

    /**
     * Escape, with one caret and nothing selected, puts the caret away ([away]); any other key brings it back, and goes
     * on to do what it does. Escape with several carets, or a selection, leaves one caret first, as everywhere, and with
     * the completion list open closes that.
     */
    fun awayKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        if (event.key == Key.Escape && editor.selections.size == 1 && editor.primary.empty && !away && assist?.completion?.open == null) {
            away = true
            return true
        }
        if (event.key !in MODIFIERS) away = false
        return false
    }

    suspend fun pointer(scope: PointerInputScope, focus: FocusRequester) = scope.awaitPointerEventScope {
        var lastPress = 0L
        var clicks = 0
        var lastPoint = Offset.Zero
        var dragFrom: Pair<Place, Place>? = null
        var dragUnit = 1
        // A press uncovers the markup it lands in, which moves the text under a still pointer: the press selects only
        // once the pointer itself has moved.
        var dragging = false
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: continue
            when (event.type) {
                PointerEventType.Scroll -> {
                    // A code block scrolled sideways by it took it.
                    if (change.isConsumed) continue
                    ctrlHeld = event.keyboardModifiers.let { it.pointerCtrl || (ditto.ide.Disk.mac && it.pointerMeta) }
                    // As many lines a notch as the system scrolls, a page where it turns a notch into one.
                    val page = (list.layoutInfo.viewportSize.height / lineHeight).coerceAtLeast(1f)
                    scrollDelta(event.wheelLines(event.wheelNotches().y, page) * lineHeight)
                    change.consume()
                    // The text moved under a pointer that did not: what it is on now, after the layout.
                    this@LiveState.scope.launch { withFrameNanos { }; hovering(pointerAt) }
                }
                PointerEventType.Press -> {
                    if (event.buttons.isSecondaryPressed && !event.buttons.isPrimaryPressed && !change.isConsumed) {
                        val menu = onContextMenu
                        val place = placeAt(change.position)
                        if (menu != null && place != null) {
                            focus.requestFocus()
                            menu(place, windowPlace.at(change.position))
                            change.consume()
                        }
                        continue
                    }
                    if (change.isConsumed || !event.buttons.isPrimaryPressed) continue
                    val head = headAt(change.position)
                    if (head != null && head.second) {
                        tables.sortBy(head.first.node, head.first.block.entry, adding = event.keyboardModifiers.pointerShift)
                        change.consume()
                        continue
                    }
                    away = false
                    focus.requestFocus()
                    val point = change.position
                    val now = change.uptimeMillis
                    clicks = if (now - lastPress < 450 && (point - lastPoint).getDistance() < 6f * density) clicks % 3 + 1 else 1
                    lastPress = now
                    lastPoint = point
                    val modifiers = event.keyboardModifiers
                    val linkMod = modifiers.pointerCtrl || (ditto.ide.Disk.mac && modifiers.pointerMeta)
                    ctrlHeld = linkMod
                    if (linkMod && clicks == 1) {
                        val link = linkAt(point)
                        if (link != null) {
                            follow(link)
                            change.consume()
                            continue
                        }
                    }
                    val place = placeAt(point) ?: continue
                    val (from, to) = when (clicks) {
                        2 -> CodeActions.wordAt(editor.buffer, place)
                        3 -> blockAround(place)
                        else -> place to place
                    }
                    dragUnit = clicks
                    dragging = false
                    dragFrom = from to to
                    if (modifiers.pointerShift && clicks == 1) {
                        val primary = editor.primary
                        editor.select(listOf(Selection(primary.anchor, place)))
                        dragFrom = primary.anchor to primary.anchor
                    } else editor.selectOne(from, to)
                    change.consume()
                }
                PointerEventType.Move, PointerEventType.Enter -> {
                    ctrlHeld = event.keyboardModifiers.let { it.pointerCtrl || (ditto.ide.Disk.mac && it.pointerMeta) }
                    if (!event.buttons.isPrimaryPressed) hovering(change.position)
                    val from = dragFrom ?: continue
                    if (!event.buttons.isPrimaryPressed) continue
                    if (!dragging && (change.position - lastPoint).getDistance() < DRAG_SLOP * density) continue
                    dragging = true
                    val place = placeAt(change.position) ?: continue
                    val (a, b) = when (dragUnit) {
                        2 -> CodeActions.wordAt(editor.buffer, place)
                        3 -> blockAround(place)
                        else -> place to place
                    }
                    editor.select(listOf(if (a < from.first) Selection(from.second, a) else Selection(from.first, maxOf(b, from.second))))
                    change.consume()
                }
                PointerEventType.Release -> {
                    dragFrom = null
                    ctrlHeld = event.keyboardModifiers.let { it.pointerCtrl || (ditto.ide.Disk.mac && it.pointerMeta) }
                    if (!event.buttons.isPrimaryPressed) hovering(change.position)
                }
                PointerEventType.Exit -> {
                    ctrlHeld = false
                    hovering(null)
                }
                else -> {}
            }
        }
    }

    /** Triple-click selection: the whole leaf at [place]. */
    private fun blockAround(place: Place): Pair<Place, Place> {
        val buffer = editor.buffer
        val leaf = ownerOf(buffer.offsetOf(place)) ?: return place to place
        return buffer.placeOf(leaf.start) to buffer.placeOf(leaf.end)
    }

    // Block lookup for keys.

    /** The deepest block containing [offset] and its shift; null between top-level blocks. */
    fun blockAt(offset: Int): Pair<Node, Int>? {
        val count = orderedCount(entries)
        val i = firstEndingAtOrAfter(entries, offset)
        if (i >= count) return null
        val entry = entries[i]
        val node = entry.node
        if (node is Footnotes) return null
        val raw = offset - entry.shift
        val from = entry.from ?: return null
        val to = entry.to ?: return null
        if (raw !in from..to) return null
        // In an HTML table, the block of it that holds the offset.
        var deepest: Node = (node as? HtmlTable)?.members?.firstOrNull { raw in (startOf(it) ?: -1)..(endOf(it) ?: -2) } ?: node
        while (true) {
            var child = deepest.firstChild
            var inner: Node? = null
            while (child != null) {
                if (child is Block) {
                    val s = startOf(child)
                    val e = endOf(child)
                    if (s != null && e != null && raw in s..e) {
                        inner = child
                        break
                    }
                }
                child = child.next
            }
            deepest = inner ?: break
        }
        return deepest to entry.shift
    }

    /** The block ending last before [offset] where [holder] holds it, a section or (null, the document) the top level, and its shift. */
    fun blockBefore(holder: Node?, offset: Int, shift: Int): Pair<Node, Int>? =
        if (holder is HtmlDetails) generateSequence(holder.lastChild) { it.previous }.firstOrNull { (endOf(it) ?: Int.MAX_VALUE) + shift < offset }?.let { it to shift }
        else entryBefore(offset)?.let { it.node to it.shift }

    /** The block starting first after [offset] where [holder] holds it, and its shift, as [blockBefore]. */
    fun blockAfter(holder: Node?, offset: Int, shift: Int): Pair<Node, Int>? =
        if (holder is HtmlDetails) generateSequence(holder.firstChild) { it.next }.firstOrNull { (startOf(it) ?: -1) + shift > offset }?.let { it to shift }
        else entryAfter(offset)?.let { it.node to it.shift }

    /** The last top-level entry ending before [offset]. */
    fun entryBefore(offset: Int): TopEntry? {
        val i = firstEndingAtOrAfter(entries, offset)
        return if (i > 0) entries[i - 1] else null
    }

    /** The first top-level entry starting after [offset]. */
    fun entryAfter(offset: Int): TopEntry? {
        val count = orderedCount(entries)
        val i = firstStartingAfter(entries, offset)
        return if (i < count) entries[i] else null
    }

    internal companion object {
        const val GAP_ID = Long.MIN_VALUE

        /** How far, in dp, a pressed pointer moves before it selects. */
        const val DRAG_SLOP = 3f

        /** Characters past which a paragraph is long: a picture's in base64, not prose. */
        const val LONG_PARAGRAPH = 16_384

        /** A text longer than this is read in parts ([MarkdownSections]), only those near the view: 8M characters. */
        const val SECTIONED_CHARS = 8 shl 20

        /** Entries a part with a fence left open at its end is read with, at most. */
        const val MERGED = 16

        /** Entries either side of those in view whose parts are read ahead. */
        const val AROUND = 8

        /** Blocks of parts read that are held before those far from the view are let go of. */
        const val KEPT = 4_000
    }
}

/**
 * Live view keys handled before [CodeKeys]. Enter: new paragraph, next list item, or next quote paragraph; on an empty
 * item, ends the list; after an alert's marker, the alert's text. Shift+Enter: hard line break. Backspace at a block start: joins with the previous paragraph, or
 * removes the list marker or quote mark. Delete at a paragraph end: joins the next paragraph.
 */
/** Keys that only change what others do, which bring no caret back. */
private val MODIFIERS = setOf(Key.ShiftLeft, Key.ShiftRight, Key.CtrlLeft, Key.CtrlRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight)

internal object LiveKeys {
    private val ORDERED = Regex("""(\d{1,9})([.)])""")

    /**
     * Live's own way with the editor's commands new-line, line-break, backspace and delete, on one caret: Enter continues
     * a list or quote and starts a paragraph, Shift+Enter breaks within it, Backspace and Delete join blocks. Whether it
     * took the command.
     */
    fun command(state: LiveState, id: String): Boolean {
        val editor = state.editor
        if (editor.readOnly || editor.selections.size != 1) return false
        if (id !in LIVE_COMMANDS) return false
        // Parse any changes not yet parsed by composition (keys can arrive between frames).
        state.reparse()
        return when (id) {
            "new-line" -> enter(state, shift = false)
            "line-break" -> enter(state, shift = true)
            "backspace" -> editor.primary.empty && backspace(state)
            else -> editor.primary.empty && delete(state)
        }
    }

    private val LIVE_COMMANDS = setOf("new-line", "line-break", "backspace", "delete")

    /** Continuation prefix for [prefix]: quote `>`s kept, everything after them turned into spaces. */
    private fun continuing(prefix: String): String {
        val quote = prefix.lastIndexOf('>')
        val kept = if (quote < 0) "" else prefix.substring(0, quote + 1) + (if (prefix.getOrNull(quote + 1) == ' ') " " else "")
        return kept + " ".repeat(prefix.length - kept.length)
    }

    private fun insert(editor: CodeEditor, text: String): Boolean =
        editor.replaceEach(EditKind.NEW_LINE) { CodeEditor.Replacement(it.start, it.end, text) }

    /** Column where [node]'s source starts on the line [lineStart]..[lineEnd], or null. */
    private fun columnOn(node: Node, shift: Int, lineStart: Int, lineEnd: Int): Int? =
        node.sourceSpans.firstOrNull { it.inputIndex + shift in lineStart..lineEnd }?.let { it.inputIndex + shift - lineStart }

    private val TASK = Regex("""^\[[ xX]\] """)

    private fun enter(state: LiveState, shift: Boolean): Boolean {
        val editor = state.editor
        val buffer = editor.buffer
        val selection = editor.primary
        val offset = buffer.offsetOf(selection.start)
        // Between blocks: start a paragraph.
        val (block, blockShift) = state.blockAt(offset) ?: return insert(editor, "\n\n")
        // Between a section's blocks: start a paragraph, as between the document's.
        if (block is HtmlDetails) return insert(editor, "\n\n")
        if (block.parent is DetailsHead) {
            // A summary is one line of HTML: Enter goes on to a paragraph of the section's.
            if (shift) return insert(editor, "<br>")
            val head = buffer.placeOf((endOf(block.parent) ?: return false) + blockShift)
            return editor.change(EditKind.NEW_LINE, listOf(CodeEditor.Replacement(head, head, "\n\n")), listOf(Selection(Place(head.line + 2, 0))))
        }
        if (block is DetailsHead || block is DetailsTail) return false
        if (block is FencedCodeBlock && editor.primary.empty) {
            ditto.ide.markdown.MarkdownFences.closing(buffer, selection.start)?.let { (text, at) ->
                return editor.replaceEach(EditKind.NEW_LINE) { CodeEditor.Replacement(it.start, it.end, text, caretAt = at) }
            }
        }
        if (block is FencedCodeBlock || block is IndentedCodeBlock || block is HtmlBlock || block is TableBlock || block is HtmlTable) return false
        val line = selection.start.line
        val lineText = buffer.line(line)
        val lineStart = buffer.offsetOf(Place(line, 0))
        val lineEnd = lineStart + lineText.length
        val prefix = lineText.take(columnOn(block, blockShift, lineStart, lineEnd) ?: 0)
        if (shift) return if (block is Paragraph) insert(editor, "\\\n" + continuing(prefix)) else false
        if (block is ListItem) {
            // Caret on the marker of an item with content: plain newline.
            if (generateSequence(block.firstChild) { it.next }.any { it !is ditto.commonmark.ext.task.list.items.TaskListItemMarker }) return false
            // Empty item: end the list by removing the marker.
            val kept = continuing(lineText.take(columnOn(block, blockShift, lineStart, lineEnd) ?: 0)).trimEnd()
            return editor.change(EditKind.NEW_LINE, listOf(CodeEditor.Replacement(Place(line, 0), Place(line, lineText.length), kept)), listOf(Selection(Place(line, kept.length))))
        }
        val item = block.parent as? ListItem
        if (item != null && block is Paragraph) {
            val itemStart = (startOf(item) ?: return false) + blockShift
            val itemLine = buffer.placeOf(itemStart).line
            val itemText = buffer.line(itemLine)
            val itemLineStart = buffer.offsetOf(Place(itemLine, 0))
            val first = generateSequence(item.firstChild) { it.next }.firstOrNull { it is Paragraph } ?: block
            val contentColumn = (startOf(first) ?: return false) + blockShift - itemLineStart
            val text = state.text.substring((startOf(block) ?: return false) + blockShift, (endOf(block) ?: return false) + blockShift)
            val task = if (block === first) TASK.find(text) else null
            if ((if (task != null) text.substring(task.value.length) else text).isBlank()) {
                val kept = continuing(itemText.take(itemStart - itemLineStart)).trimEnd()
                return editor.change(EditKind.NEW_LINE, listOf(CodeEditor.Replacement(Place(itemLine, 0), Place(line, lineText.length), kept)), listOf(Selection(Place(itemLine, kept.length))))
            }
            // Next item: same marker, number + 1, empty box for a task.
            val marker = itemText.take(contentColumn.coerceIn(0, itemText.length))
            val number = ORDERED.findAll(marker).lastOrNull()
            val next = if (number == null) marker else marker.substring(0, number.range.first) + (number.groupValues[1].toLong() + 1) + number.groupValues[2] + marker.substring(number.range.last + 1)
            return editor.grouped(EditKind.NEW_LINE.title.loc) {
                val made = insert(editor, "\n" + next + if (task != null) "[ ] " else "")
                if (made) ditto.ide.markdown.MarkdownLists.renumber(editor, editor.primary.caret.line)
                made
            }
        }
        // After an alert's marker: its first line.
        if (block is AlertTitle) return insert(editor, "\n" + continuing(prefix))
        // In a quote: next quote paragraph.
        if (block.parent is BlockQuote) return insert(editor, "\n" + continuing(prefix).trimEnd() + "\n" + continuing(prefix))
        if (block is Paragraph || block is Heading) return insert(editor, "\n\n")
        return false
    }

    /**
     * Replaces the blank lines after offset [end] (up to the next block or the text end) with one blank line (or one
     * newline at the text end), then puts the caret at [caret] if given.
     */
    private fun closeGap(state: LiveState, end: Int, caret: Place?) {
        val editor = state.editor
        val buffer = editor.buffer
        val text = state.text
        var stop = end
        while (stop < text.length && (text[stop] == '\n' || text[stop] == ' ' || text[stop] == '\t')) stop++
        // At the text's end the empty lines are the person's to keep: more than one empty line comes down to one, one goes only on a second press.
        val breaks = text.subSequence(end, stop).count { it == '\n' }
        val wanted = if (stop >= text.length) (if (end >= text.length) "" else if (breaks > 2) "\n\n" else "\n") else if (end == 0) "" else "\n\n"
        val after = caret ?: editor.primary.caret
        if (text.subSequence(end, stop).toString() == wanted) {
            editor.selectOne(after)
            return
        }
        editor.change(EditKind.DELETE, listOf(CodeEditor.Replacement(buffer.placeOf(end), buffer.placeOf(stop), wanted)), listOf(Selection(if (caret != null) caret else buffer.placeOf(end))))
    }

    private fun backspace(state: LiveState): Boolean {
        val editor = state.editor
        val buffer = editor.buffer
        val caret = editor.primary.caret
        val offset = buffer.offsetOf(caret)
        val inside = state.blockAt(offset)
        if ((inside == null || inside.first is HtmlDetails) && buffer.line(caret.line).isBlank()) {
            // On a blank line between blocks: close the gap to one blank line, caret to the previous block's end.
            val (before, beforeShift) = state.blockBefore(inside?.first, offset, inside?.second ?: 0) ?: return false
            val end = (endOf(before) ?: return false) + beforeShift
            closeGap(state, end, buffer.placeOf(end))
            return true
        }
        val (block, shift) = inside ?: return false
        if (block is BlockQuote && block.firstChild is AlertTitle && state.emptyLineIn(block, shift) == offset - shift) {
            // On an alert's empty line: the line goes, caret to the end of the one before.
            val before = Place(caret.line - 1, buffer.lineLength(caret.line - 1))
            return editor.change(EditKind.DELETE, listOf(CodeEditor.Replacement(before, Place(caret.line, buffer.lineLength(caret.line)), "")), listOf(Selection(before)))
        }
        // Only at the paragraph's first visible character (after a hidden task box).
        val leaf = state.ownerOf(offset)
        if (block !is Paragraph || leaf?.node !== block || leaf.toDisplay(offset) != 0) return false
        val parent = block.parent
        if (parent is ListItem && parent.firstChild?.let { if (it is ditto.commonmark.ext.task.list.items.TaskListItemMarker) it.next else it } === block) {
            // At an item's content start (marker hidden): remove the marker; at the marker's own start, let normal backspace join lines.
            val itemStart = (startOf(parent) ?: return false) + shift
            if (offset <= itemStart) return false
            val from = buffer.placeOf(itemStart)
            return editor.grouped(EditKind.DELETE.title.loc) {
                val made = editor.change(EditKind.DELETE, listOf(CodeEditor.Replacement(from, caret, "")), listOf(Selection(from)))
                if (made) ditto.ide.markdown.MarkdownLists.renumber(editor, from.line)
                made
            }
        }
        if (block.previous is AlertTitle) {
            // At the start of an alert's text: into its marker, which is no text to join.
            editor.selectOne(buffer.placeOf((endOf(block.previous) ?: return false) + shift))
            return true
        }
        if (parent is BlockQuote && parent.firstChild === block) {
            val line = buffer.line(caret.line)
            val mark = line.indexOf('>')
            if (mark < 0 || mark >= caret.column) return false
            val from = Place(caret.line, mark)
            return editor.change(EditKind.DELETE, listOf(CodeEditor.Replacement(from, caret, "")), listOf(Selection(from)))
        }
        if (parent is DetailsHead) {
            // At a summary's start: into its tags, which are no text to join.
            editor.selectOne(buffer.placeOf(offset - 1))
            return true
        }
        if (parent is Document || parent is HtmlDetails) {
            // At a paragraph start: join with the previous paragraph or heading.
            val (before, beforeShift) = state.blockBefore(parent, offset, shift) ?: return false
            if (before !is Paragraph && before !is Heading) {
                // A section's summary, where its first block comes to its start.
                val last = (before as? DetailsHead)?.lastChild ?: before
                editor.selectOne(buffer.placeOf((endOf(last) ?: return false) + beforeShift))
                return true
            }
            val end = buffer.placeOf((endOf(before) ?: return false) + beforeShift)
            return editor.change(EditKind.DELETE, listOf(CodeEditor.Replacement(end, caret, "")), listOf(Selection(end)))
        }
        return false
    }

    private fun delete(state: LiveState): Boolean {
        val editor = state.editor
        val buffer = editor.buffer
        val caret = editor.primary.caret
        val offset = buffer.offsetOf(caret)
        val inside = state.blockAt(offset)
        if ((inside == null || inside.first is HtmlDetails) && buffer.line(caret.line).isBlank()) {
            // On a blank line between blocks: close the gap to one blank line, caret to the next block's start.
            val holder = inside?.first
            val holderShift = inside?.second ?: 0
            state.blockAfter(holder, offset, holderShift) ?: return false
            val before = state.blockBefore(holder, offset, holderShift)
            val end = before?.let { (node, nodeShift) -> (endOf(node) ?: return false) + nodeShift } ?: 0
            closeGap(state, end, null)
            // The next block is the first text after the gap closed.
            var start = end
            while (start < state.text.length && state.text[start].isWhitespace()) start++
            if (start >= state.text.length) return true
            editor.selectOne(buffer.placeOf(start))
            return true
        }
        val (block, shift) = inside ?: return false
        // A summary's closing tag stays after it.
        if (block.parent is DetailsHead) return offset == (endOf(block) ?: return false) + shift
        val holder = block.parent
        if ((block !is Paragraph && block !is Heading) || holder !is Document && holder !is HtmlDetails) return false
        if (offset != (endOf(block) ?: return false) + shift) return false
        val (after, afterShift) = state.blockAfter(holder, offset, shift) ?: return false
        // A section's closing tag stays where it is.
        if (after is DetailsTail) return true
        if (after !is Paragraph) return false
        val start = buffer.placeOf((startOf(after) ?: return false) + afterShift)
        return editor.change(EditKind.DELETE, listOf(CodeEditor.Replacement(caret, start, "")), listOf(Selection(caret)))
    }
}
