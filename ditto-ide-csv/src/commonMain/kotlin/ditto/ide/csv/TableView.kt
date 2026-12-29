package ditto.ide.csv

import androidx.compose.foundation.gestures.Orientation
import ditto.ide.LocalDocumentFoot
import ditto.ide.LocalSwitchReach
import ditto.ide.LocalSwitchRoom
import ditto.ide.code.LaneBar
import ditto.ide.code.ScrollLane
import ditto.ide.code.codePointText
import ditto.ide.code.nanoTime
import ditto.ide.code.typedCodePoint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed as pointerShift
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.input.pointer.PointerEventPass
import toolkit.ui.MenuItem
import toolkit.ui.PopupMenu
import toolkit.text.loc
import com.isycat.compose.ditto.DittoIcons
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoColors
import ditto.ide.code.CodeFaces
import ditto.ide.code.CodeTheme
import ditto.ide.code.DEFAULT_FONT
import ditto.ide.code.ShapedText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import toolkit.ui.Theme
import toolkit.ui.WindowPlace
import toolkit.ui.widgetPlatform
import toolkit.ui.windowPlace
import toolkit.ui.wheelLines
import toolkit.ui.wheelNotches
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The rows shown worked out again whenever what is asked of them changes (sort, filters, find, header), off the UI
 * thread from a snapshot of the records, the latest ask cancelling one still running; after an edit, a moment after
 * typing stops, so only the find query's matches follow it (rows sorted or filtered stay where they are until asked
 * again, as spreadsheets keep them).
 */
@Composable
fun TableRowsRunner(state: TableState) {
    LaunchedEffect(state) {
        var lastAsk: Any? = null
        snapshotFlow { listOf(state.sort, state.filters.toMap(), state.valueFilters.toMap(), state.find, state.onlyMatching, state.header, state.format, state.rebuilds) to state.editor.revision }
            .collectLatest { (ask, _) ->
                val edited = ask == lastAsk
                lastAsk = ask
                if (!state.reordered) {
                    state.working = false
                    state.shown(null)
                    return@collectLatest
                }
                if (edited) {
                    if (state.find.text.isEmpty()) return@collectLatest
                    delay(EDIT_SETTLE_MS)
                }
                state.working = true
                val revision = state.editor.buffer.revision
                val records = state.index.snapshot()
                val header = state.headerRecords
                val filters = state.filters.toMap()
                val values = state.valueFilters.toMap()
                val find = state.find
                val onlyMatching = state.onlyMatching
                val sort = state.sort
                val made = withContext(Dispatchers.Default) {
                    val job = coroutineContext
                    TableRows.compute(records, header, filters, find, onlyMatching, sort, values) { !job.isActive }
                } ?: return@collectLatest
                // An edit made while they were worked out: they number the records as they were, and the run it starts makes them again.
                if (state.editor.buffer.revision != revision) return@collectLatest
                if (edited) {
                    // Rows stay where they are after an edit: only the matches are new.
                    val now = state.rows
                    state.shown(if (now != null) TableRows(now.order, made.matches, made.error) else made)
                } else {
                    state.shown(made)
                }
                state.working = false
            }
    }
}

private const val EDIT_SETTLE_MS = 150L

/** Shaped values, by their text, kept while drawn often: a frame shapes only what scrolled into sight. */
private class ShapedCache(private val faces: CodeFaces) : AutoCloseable {
    // Least recently used first: a value shown again moves to the end; past [LIMIT] the first is closed and dropped.
    private val plain = LinkedHashMap<String, ShapedText>()
    private val bold = LinkedHashMap<String, ShapedText>()

    fun of(text: String, strong: Boolean = false): ShapedText {
        val shaped = if (strong) bold else plain
        shaped.remove(text)?.let { return it.also { kept -> shaped[text] = kept } }
        val made = faces.shape(text, bold = strong, italic = false)
        shaped[text] = made
        if (shaped.size > LIMIT) {
            val eldest = shaped.entries.iterator().next()
            eldest.value.close()
            shaped.remove(eldest.key)
        }
        return made
    }

    override fun close() {
        for (shaped in listOf(plain, bold)) {
            shaped.values.forEach { it.close() }
            shaped.clear()
        }
    }

    companion object {
        const val LIMIT = 4096
    }
}

/** Where the table's parts lie, in pixels, as last drawn. */
private class TableLayout(
    val rowHeight: Float, val headerHeight: Float, val gutter: Float, val pad: Float,
    /** How large the marks beside a column's name are. */
    val icon: Float,
    /** Where each column begins, from the left of the cells, and one more for where the last ends. */
    val lefts: FloatArray,
    /** Where the header stands: under the room over the table until that is scrolled away, then at the view's top. */
    val head: Float,
) {
    /** Where the rows show from, under the header. */
    val top: Float get() = head + headerHeight

    fun inHeader(y: Float): Boolean = y >= head && y < top

    val contentWidth: Float get() = lefts.last()

    fun columnAt(x: Float): Int {
        // The last column that begins at or before x.
        var low = 0
        var high = lefts.size - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (lefts[middle] <= x) low = middle else high = middle - 1
        }
        return low.coerceIn(0, lefts.size - 2)
    }
}

/**
 * [state]'s table, drawn as spreadsheets draw one: a header that stays at the top, row numbers down the left, the
 * selection, the find query's matches, and the cell being typed into. Rows and columns are drawn only where they
 * show, so a million rows scroll as ten do.
 */
@Composable
fun TableView(
    state: TableState,
    theme: CodeTheme,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    takeKeys: Int = 0,
    /** Keys the document takes before the table (saving), true where one was taken. */
    onKey: (KeyEvent) -> Boolean = { false },
) {
    val density = LocalDensity.current.density
    state.topRoom = LocalSwitchRoom.current.value * density
    // The interface's letters, at the size the code's are chosen in: 13, as the code's own ([DEFAULT_FONT]).
    val scale = density * (theme.font ?: DEFAULT_FONT).size / DEFAULT_FONT.size
    val faces = remember(scale) { CodeFaces.interfaceLetters(13f * scale) }
    val small = remember(scale) { CodeFaces.interfaceLetters(11f * scale) }
    val cache = remember(faces) { ShapedCache(faces) }
    val smallCache = remember(small) { ShapedCache(small) }
    val paints = remember { TablePaints() }
    DisposableEffect(faces) { onDispose { cache.close(); smallCache.close(); faces.close(); small.close() } }
    val colors = Ditto.colors
    TableRowsRunner(state)
    val work = rememberCoroutineScope()

    var viewWidth by remember { mutableStateOf(0f) }
    var viewHeight by remember { mutableStateOf(0f) }
    val columns = state.columns
    val rowCount = state.rowCount
    val layout = currentLayout(state, faces, scale)
    val rowHeight = layout.rowHeight
    val gutter = layout.gutter
    val pad = layout.pad
    val lefts = layout.lefts
    val bodyHeight = max(0f, viewHeight - layout.headerHeight)
    val bodyWidth = max(0f, viewWidth - gutter)
    // The tools over its foot leave the last rows clear once it is scrolled to its end.
    val foot = (TABLE_FOOT + LocalDocumentFoot.current.lift).value * density
    val maxY = max(0f, state.topRoom + rowCount * rowHeight - bodyHeight + foot)
    // Scrolled down, the header stands at the view's top, where the switch floats over its right end: a table reaching that
    // far scrolls on past its last column, so that every column's name can be brought clear of it.
    val beyond = if (maxY > 0f) max(pad, LocalSwitchReach.current.value * density) else pad
    val maxX = max(0f, layout.contentWidth - bodyWidth + beyond)
    if (state.scrollY > maxY) state.scrollY = maxY
    if (state.scrollX > maxX) state.scrollX = maxX
    // The rows in sight may hold more values than the sample did: the table widens to show them.
    val firstShown = floor(state.rowsFrom / rowHeight).toInt().coerceAtLeast(0)
    val lastShown = min(rowCount - 1, floor((state.rowsFrom + bodyHeight) / rowHeight).toInt())
    LaunchedEffect(firstShown, lastShown, state.structure, state.editor.revision) { if (lastShown >= firstShown) state.seen(firstShown, lastShown) }
    var hovered by remember { mutableStateOf(-1) }
    var menu by remember { mutableStateOf<TableMenuAt?>(null) }
    var valueList by remember { mutableStateOf<ValueListAt?>(null) }
    val place = remember { WindowPlace() }

    // The caret brought into view each time it moves by the keyboard or a click.
    LaunchedEffect(state.reveals, viewHeight, viewWidth) {
        if (viewHeight == 0f) return@LaunchedEffect
        val top = state.caret.row * rowHeight
        // At the first row the room over the table shows too.
        if (top < state.rowsFrom) state.scrollY = if (state.caret.row == 0) 0f else state.topRoom + top
        else if (state.topRoom + top + rowHeight > state.scrollY + bodyHeight - foot) state.scrollY = (state.topRoom + top + rowHeight - bodyHeight + foot).coerceIn(0f, maxY)
        val c = state.caret.column.coerceAtMost(columns - 1)
        val left = lefts[c]
        val right = lefts[c + 1]
        if (left < state.scrollX) state.scrollX = left
        else if (right > state.scrollX + bodyWidth) state.scrollX = if (c == columns - 1) maxX else min(maxX, right - bodyWidth)
    }

    BoxWithConstraints(modifier) {
        viewWidth = constraints.maxWidth.toFloat()
        viewHeight = constraints.maxHeight.toFloat()
        LaunchedEffect(takeKeys) { if (takeKeys > 0 && state.editing == null) focusRequester.requestFocus() }
        var pointerIcon by remember { mutableStateOf(PointerIcon.Default) }
        Box(
            Modifier.fillMaxSize()
                .focusRequester(focusRequester)
                .tableInput(state) {
                    // The caret's cell where it shows, for the input method's candidates.
                    val shown = currentLayout(state, faces, scale)
                    if (state.rowCount == 0) null else {
                        val c = state.caret.column.coerceIn(0, shown.lefts.size - 2)
                        val left = shown.gutter + shown.lefts[c] - state.scrollX
                        val top = shown.top + state.caret.row * shown.rowHeight - state.rowsFrom
                        androidx.compose.ui.geometry.Rect(left, top, shown.gutter + shown.lefts[c + 1] - state.scrollX, top + shown.rowHeight)
                    }
                }
                .focusable()
                .onKeyEvent { event -> onKey(event) || tableKey(state, event, (bodyHeight / rowHeight).toInt().coerceAtLeast(1), work) }
                .pointerHoverIcon(pointerIcon)
                .windowPlace(place)
                .pointerInput(state, layout.rowHeight, layout.gutter, layout.headerHeight) {
                    var dragging = false
                    var resizing = -1
                    var resizeFrom = 0f
                    var resizeWidth = 0f
                    var lastClick = 0L
                    var lastCell: Cell? = null
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            val point = change.position
                            val shown = currentLayout(state, faces, scale)
                            when (event.type) {
                                PointerEventType.Scroll -> {
                                    val delta = event.wheelNotches()
                                    val page = (bodyHeight / shown.rowHeight).coerceAtLeast(1f)
                                    val down = event.wheelLines(delta.y, page) * shown.rowHeight
                                    val across = event.wheelLines(delta.x, page) * shown.rowHeight
                                    if (event.keyboardModifiers.pointerShift && delta.x == 0f) scrollBy(state, down, 0f, maxX, maxY)
                                    else scrollBy(state, across, down, maxX, maxY)
                                    change.consume()
                                }
                                PointerEventType.Move -> {
                                    if (resizing >= 0) {
                                        state.widths[resizing] = max(TableState.MIN_CHARS * faces.cell, resizeWidth + point.x - resizeFrom)
                                    } else if (dragging) {
                                        cellAt(state, shown, point)?.let { state.select(it, extend = true) }
                                    } else {
                                        val inHeader = shown.inHeader(point.y) && point.x >= shown.gutter
                                        pointerIcon = if (inHeader && edgeAt(state, shown, point.x) >= 0) widgetPlatform.acrossPointer else PointerIcon.Default
                                        hovered = if (inHeader) shown.columnAt(point.x - shown.gutter + state.scrollX) else -1
                                    }
                                }
                                PointerEventType.Press -> {
                                    if (event.buttons.isSecondaryPressed) {
                                        // A right-click's menu: a column name's, or a cell's, the cell selected first where it is not.
                                        focusRequester.requestFocus()
                                        state.stopEditing(commit = true)
                                        if (shown.inHeader(point.y) && point.x >= shown.gutter) {
                                            menu = TableMenuAt(shown.columnAt(point.x - shown.gutter + state.scrollX), null, place.at(point))
                                        } else if (point.y >= shown.top) {
                                            cellAt(state, shown, point)?.let { cell ->
                                                val (from, to) = state.selected
                                                if (cell.row !in from.row..to.row || cell.column !in from.column..to.column) state.select(cell)
                                                menu = TableMenuAt(cell.column, cell, place.at(point))
                                            }
                                        }
                                        change.consume()
                                        continue
                                    }
                                    if (!event.buttons.isPrimaryPressed) continue
                                    focusRequester.requestFocus()
                                    state.stopEditing(commit = true)
                                    val now = nanoTime() / 1_000_000
                                    val edge = if (shown.inHeader(point.y)) edgeAt(state, shown, point.x) else -1
                                    if (edge >= 0) {
                                        if (now - lastClick < DOUBLE_CLICK_MS && lastCell == Cell(-1, edge)) {
                                            // A double click on a column's edge fits it to its values, as spreadsheets do.
                                            state.widths.remove(edge)
                                            resizing = -1
                                        } else {
                                            resizing = edge
                                            resizeFrom = point.x
                                            resizeWidth = shown.lefts[edge + 1] - shown.lefts[edge]
                                        }
                                        lastCell = Cell(-1, edge)
                                        lastClick = now
                                        change.consume()
                                        continue
                                    }
                                    if (shown.inHeader(point.y) && point.x >= shown.gutter) {
                                        val at = point.x - shown.gutter + state.scrollX
                                        val column = shown.columnAt(at)
                                        val head = headOf(state, column, shown, cache, smallCache)
                                        if (at in head.funnel || (point.y - shown.head > shown.headerHeight * 0.55f && state.filterSaid(column).isNotEmpty())) {
                                            // The funnel, or what the column is filtered by, opens its value list, under it.
                                            valueList = ValueListAt(column, place.at(Offset(shown.gutter + shown.lefts[column] - state.scrollX, shown.top)))
                                        } else if (at in head.arrow) {
                                            // The arrow beside a name sorts by its column: up, down, then as written; Shift held adds it to the columns sorted by.
                                            state.sortBy(column, adding = event.keyboardModifiers.pointerShift)
                                        } else if (state.rowCount > 0) {
                                            // A click on the name selects the column, Shift held from the caret's, as spreadsheets do.
                                            if (!event.keyboardModifiers.pointerShift) state.select(Cell(0, column))
                                            else state.select(Cell(0, state.caret.column))
                                            state.select(Cell(state.rowCount - 1, column), extend = true)
                                        }
                                        change.consume()
                                        continue
                                    }
                                    if (point.y < shown.top) continue
                                    if (point.x < shown.gutter) {
                                        // A click on a row's number selects the row.
                                        val row = ((point.y - shown.top + state.rowsFrom) / shown.rowHeight).toInt()
                                        if (row < state.rowCount) {
                                            if (event.keyboardModifiers.pointerShift) state.select(Cell(row, state.columns - 1), extend = true)
                                            else {
                                                state.select(Cell(row, 0))
                                                state.select(Cell(row, state.columns - 1), extend = true)
                                            }
                                        }
                                        change.consume()
                                        continue
                                    }
                                    val cell = cellAt(state, shown, point) ?: continue
                                    if (now - lastClick < DOUBLE_CLICK_MS && lastCell == cell) {
                                        state.select(cell)
                                        state.startEditing()
                                    } else {
                                        state.select(cell, extend = event.keyboardModifiers.pointerShift)
                                        dragging = true
                                    }
                                    lastCell = cell
                                    lastClick = now
                                    change.consume()
                                }
                                PointerEventType.Exit -> {
                                    hovered = -1
                                    if (resizing < 0) pointerIcon = PointerIcon.Default
                                }
                                PointerEventType.Release -> {
                                    dragging = false
                                    resizing = -1
                                }
                                else -> {}
                            }
                        }
                    }
                }
                .drawBehind {
                    // What is drawn reads the state, so a change redraws without composing anew.
                    state.editor.revision
                    state.structure
                    state.caret
                    state.anchor
                    state.scrollX
                    state.scrollY
                    state.sort
                    state.filters.toMap()
                    state.valueFilters.toMap()
                    state.composing
                    drawTable(state, layout, faces, cache, small, smallCache, paints, colors, hovered)
                },
        )
        menu?.let { shownMenu ->
            TableMenu(state, shownMenu, work, openValues = { column -> valueList = ValueListAt(column, shownMenu.at) }) {
                menu = null
                focusRequester.requestFocus()
            }
        }
        valueList?.let { list -> ValueList(state, list) { valueList = null; focusRequester.requestFocus() } }
        state.editing?.let { cell -> CellEditor(state, cell, layout, faces, colors, focusRequester) }
        LaneBar(
            remember(state) { TableScrollbar(state, vertical = true) }.also { it.update(state.topRoom + rowCount * rowHeight + foot, bodyHeight, maxY) },
            Orientation.Vertical, theme.palette, Modifier.align(Alignment.TopEnd).fillMaxHeight().padding(top = (layout.headerHeight / density).dp, bottom = ScrollLane.WIDTH.dp),
        )
        LaneBar(
            remember(state) { TableScrollbar(state, vertical = false) }.also { it.update(layout.contentWidth + beyond, bodyWidth, maxX) },
            Orientation.Horizontal, theme.palette, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = (gutter / density).dp, end = ScrollLane.WIDTH.dp),
        )
    }
}

private const val DOUBLE_CLICK_MS = 400L

/** How much of the accent lightens the caret's cell among those selected. */
private const val CARET_LIGHTER = 0.16f

/** How wide [column] is fitted to its values. */
private fun fittedWidth(state: TableState, column: Int, faces: CodeFaces, pad: Float): Float = state.fittedChars(column) * faces.cell + 2 * pad

/** Where what a column's head shows lies across, from the left of the cells: its name, the sort arrow with its place, and the funnel. */
private class TableHead(val name: ClosedFloatingPointRange<Float>, val arrow: ClosedFloatingPointRange<Float>, val funnel: ClosedFloatingPointRange<Float>, val right: Boolean)

/**
 * [column]'s head: the name with the arrow and the funnel after it, or for a column of numbers against its right edge with
 * them before it. They keep their room whether they show or not, so the name never moves under the pointer.
 */
private fun headOf(state: TableState, column: Int, layout: TableLayout, cache: ShapedCache, small: ShapedCache): TableHead {
    val left = layout.lefts[column] + layout.pad
    val right = layout.lefts[column + 1] - layout.pad
    val icon = layout.icon
    val gap = icon * 0.35f
    val at = if (state.sort.size > 1) state.sort.indexOfFirst { it.column == column } else -1
    val arrow = icon + if (at >= 0) small.of((at + 1).toString()).width + icon * 0.1f else 0f
    val shown = state.columnName(column).take(2 * TableState.MAX_CHARS)
    val name = min(cache.of(shown, strong = state.header).width, max(0f, right - left - arrow - icon - 2 * gap))
    return if (state.numeric.getOrElse(column) { false }) {
        val arrowRight = right - name - gap
        TableHead(right - name..right, arrowRight - arrow..arrowRight, arrowRight - arrow - gap - icon..arrowRight - arrow - gap, right = true)
    } else {
        val arrowLeft = left + name + gap
        TableHead(left..left + name, arrowLeft..arrowLeft + arrow, arrowLeft + arrow + gap..arrowLeft + arrow + gap + icon, right = false)
    }
}

/** The paints a table draws with, made once. */
private class TablePaints {
    val text = Paint().apply { isAntiAlias = true }
    val fill = Paint()
    val stroke = Paint().apply { mode = org.jetbrains.skia.PaintMode.STROKE }
}

/** The layout as it stands, widths dragged since it was last composed too; [scale] is the pixels in a dp at the table's text size. */
private fun currentLayout(state: TableState, faces: CodeFaces, scale: Float): TableLayout {
    val pad = 16f * scale
    val lefts = FloatArray(state.columns + 1)
    for (c in 0 until state.columns) lefts[c + 1] = lefts[c] + (state.widths[c] ?: fittedWidth(state, c, faces, pad))
    val gutter = max(56f * scale, ceil(maxOf(1, state.index.size - state.headerRecords).toString().length * faces.cell + 28f * scale))
    return TableLayout(ceil(32f * scale), ceil(48f * scale), gutter, pad, 14f * scale, lefts, state.headTop)
}

private fun scrollBy(state: TableState, dx: Float, dy: Float, maxX: Float, maxY: Float) {
    state.scrollX = (state.scrollX + dx).coerceIn(0f, maxX)
    state.scrollY = (state.scrollY + dy).coerceIn(0f, maxY)
}

/** The cell under [point], or null off the cells. */
private fun cellAt(state: TableState, layout: TableLayout, point: Offset): Cell? {
    if (state.rowCount == 0) return null
    val row = floor((point.y - layout.top + state.rowsFrom) / layout.rowHeight).toInt().coerceIn(0, state.rowCount - 1)
    val column = layout.columnAt(max(0f, point.x - layout.gutter) + state.scrollX)
    return Cell(row, column)
}

/** The column whose right edge is under [x] in the header, within a few pixels, or -1. */
private fun edgeAt(state: TableState, layout: TableLayout, x: Float): Int {
    if (x < layout.gutter) return -1
    val at = x - layout.gutter + state.scrollX
    val c = layout.columnAt(at)
    val slop = 4f
    if (kotlin.math.abs(layout.lefts[c + 1] - at) <= slop) return c
    if (c > 0 && kotlin.math.abs(layout.lefts[c] - at) <= slop) return c - 1
    return -1
}

/** The keys a table answers as spreadsheets do; true where one was taken. */
private fun tableKey(state: TableState, event: KeyEvent, page: Int, work: CoroutineScope): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val control = event.isCtrlPressed || event.isMetaPressed
    val shift = event.isShiftPressed
    val caret = state.caret
    val last = Cell(maxOf(0, state.rowCount - 1), maxOf(0, state.columns - 1))
    fun move(to: Cell) = state.select(to, extend = shift)
    when {
        control && event.key == Key.F && !shift -> state.showFind(true)
        control && event.key == Key.R && !shift -> state.showFind(true, replace = true)
        control && event.key == Key.Z && !shift -> state.editor.undo.undo()
        control && (event.key == Key.Y || (event.key == Key.Z && shift)) -> state.editor.undo.redo()
        control && event.key == Key.C -> state.editor.clipboard.text = state.copied()
        control && event.key == Key.X -> {
            state.editor.clipboard.text = state.copied()
            state.clear()
        }
        control && event.key == Key.V -> state.editor.clipboard.text?.let(state::paste)
        control && event.key == Key.A -> {
            state.select(Cell(0, 0))
            state.select(last, extend = true)
        }
        control && event.key == Key.MoveHome -> move(Cell(0, if (shift) caret.column else 0))
        control && event.key == Key.MoveEnd -> move(Cell(last.row, if (shift) caret.column else last.column))
        // Ctrl with an arrow goes to the table's edge that way.
        control && event.key == Key.DirectionUp -> move(caret.copy(row = 0))
        control && event.key == Key.DirectionDown -> move(caret.copy(row = last.row))
        control && event.key == Key.DirectionLeft -> move(caret.copy(column = 0))
        control && event.key == Key.DirectionRight -> move(caret.copy(column = last.column))
        control && shift && event.key == Key.Delete -> work.launch { state.deleteColumns() }
        control && event.key == Key.Delete -> state.deleteRows()
        control -> return false
        event.isAltPressed && shift && event.key == Key.Insert -> work.launch { state.addColumn() }
        event.isAltPressed && event.key == Key.Insert -> state.addRow()
        event.key == Key.DirectionUp -> move(caret.copy(row = caret.row - 1))
        event.key == Key.DirectionDown -> move(caret.copy(row = caret.row + 1))
        event.key == Key.DirectionLeft -> move(caret.copy(column = caret.column - 1))
        event.key == Key.DirectionRight -> move(caret.copy(column = caret.column + 1))
        event.key == Key.PageUp -> move(caret.copy(row = caret.row - page))
        event.key == Key.PageDown -> move(caret.copy(row = caret.row + page))
        event.key == Key.MoveHome -> move(caret.copy(column = 0))
        event.key == Key.MoveEnd -> move(caret.copy(column = last.column))
        event.key == Key.Tab -> state.select(caret.copy(column = caret.column + if (shift) -1 else 1))
        event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.F2 -> state.startEditing()
        event.key == Key.Delete || event.key == Key.Backspace -> state.clear()
        event.key == Key.Escape -> when {
            state.findShown -> state.showFind(false)
            state.filtering -> state.filtering = false
            state.anchor != state.caret -> state.select(caret)
            else -> return false
        }
        event.isAltPressed -> return false
        else -> {
            // A character typed starts typing into the cell, over what it held, as spreadsheets do.
            val code = event.typedCodePoint
            if (code < 32 || code in 0x7F..0x9F) return false
            state.startEditing(codePointText(code))
        }
    }
    return true
}

/**
 * Draws the cells in sight, the header over them, the row numbers beside them, as the design's tables look (compose-lib's
 * `Table`, which keeps every row it shows in memory, where this one draws a million out of the file's text).
 */
private fun DrawScope.drawTable(
    state: TableState, layout: TableLayout, faces: CodeFaces, cache: ShapedCache, small: CodeFaces, smallCache: ShapedCache, paints: TablePaints, colors: DittoColors, hovered: Int,
) {
    val width = size.width
    val height = size.height
    val rowCount = state.rowCount
    val rh = layout.rowHeight
    val scale = layout.icon / 14f
    val firstRow = floor(state.rowsFrom / rh).toInt().coerceAtLeast(0)
    val lastRow = min(rowCount - 1, floor((state.rowsFrom + height - layout.top) / rh).toInt())
    val firstColumn = layout.columnAt(state.scrollX)
    val lastColumn = layout.columnAt(state.scrollX + width - layout.gutter)
    val rows = state.rows
    val (from, to) = state.selected
    val sort = state.sort
    val foreground = colors.onSurface.toArgb()
    val muted = colors.onSurfaceVariant.toArgb()
    val picked = colors.secondaryContainer.toArgb()
    val pickedText = colors.onSecondaryContainer.toArgb()
    val caretCell = lerp(colors.secondaryContainer, colors.primary, CARET_LIGHTER).toArgb()
    // What Find matches in a selected cell, the caret's too, stands out from both grounds.
    val foundPicked = lerp(colors.secondaryContainer, colors.primary, 2 * CARET_LIGHTER).toArgb()
    val hair = max(1f, floor(density))
    val paint = paints.text
    val fill = paints.fill
    fun baseline(top: Float, of: CodeFaces) = top + (rh - of.lineHeight) / 2f + of.baseline
    drawIntoCanvas { canvas ->
        val skia = canvas.skiaCanvas
        val x0 = layout.gutter - state.scrollX
        fun colX(c: Int) = x0 + layout.lefts[c.coerceIn(0, state.columns)]
        fun rowY(r: Int) = layout.top + r * rh - state.rowsFrom

        // The rows' grounds take turns as the rows are shown, sorted or filtered too, across the whole view.
        skia.save()
        skia.clipRect(Rect.makeLTRB(0f, layout.top, width, height))
        for (row in firstRow..lastRow) {
            fill.color = (if (row % 2 == 0) colors.surfaceLow else colors.surfaceContainer).toArgb()
            skia.drawRect(Rect.makeLTRB(0f, rowY(row), width, rowY(row + 1)), fill)
        }
        skia.restore()
        // The window's own ground only where nothing of the table lies: painted under the rows too, it cost a frame a tenth more.
        fill.color = colors.surface.toArgb()
        if (layout.head > 0f) skia.drawRect(Rect.makeLTRB(0f, 0f, width, layout.head), fill)
        val under = max(layout.top, rowY(lastRow + 1))
        if (under < height) skia.drawRect(Rect.makeLTRB(0f, under, width, height), fill)

        // Cells.
        skia.save()
        skia.clipRect(Rect.makeLTRB(layout.gutter, layout.top, width, height))
        // The cells selected are one shape, the caret's a step lighter.
        val chosen = if (rowCount == 0) null else org.jetbrains.skia.RRect.makeLTRB(
            colX(from.column), rowY(from.row).coerceIn(-rh, height + rh), colX(to.column + 1), rowY(to.row + 1).coerceIn(-rh, height + rh), 6f * scale,
        )
        if (chosen != null) {
            skia.save()
            skia.clipRRect(chosen, org.jetbrains.skia.ClipMode.INTERSECT, true)
            fill.color = picked
            skia.drawRect(chosen, fill)
            fill.color = caretCell
            skia.drawRect(Rect.makeLTRB(colX(state.caret.column), rowY(state.caret.row), colX(state.caret.column + 1), rowY(state.caret.row + 1)), fill)
            skia.restore()
        }
        for (row in firstRow..lastRow) {
            val record = state.recordOf(row)
            val values = state.index.values(record)
            val y = rowY(row)
            for (c in firstColumn..lastColumn) {
                val left = colX(c) + layout.pad
                val right = colX(c + 1) - layout.pad
                val chosenCell = row in from.row..to.row && c in from.column..to.column
                val ink = if (chosenCell) pickedText else foreground
                if (row == state.caret.row && c == state.caret.column && state.composing.isNotEmpty()) {
                    // Text an input method is composing shows in place of the cell's value, underlined, as it will type over it.
                    val shaped = cache.of(state.composing)
                    paint.color = ink
                    shaped.blob?.let { skia.drawTextBlob(it, left, baseline(y, faces), paint) }
                    fill.color = ink
                    val underline = baseline(y, faces) + 2f * scale
                    skia.drawRect(Rect.makeLTRB(left, underline, min(right, left + shaped.width), underline + hair), fill)
                    continue
                }
                val value = values.getOrNull(c) ?: continue
                if (value.isEmpty()) continue
                val ground = if (rows != null && rows.matches.isNotEmpty() && rows.matches(record, c)) (if (chosenCell) foundPicked else picked) else null
                val number = state.numeric.getOrElse(c) { false } && value.trim().toDoubleOrNull() != null
                drawValue(skia, cache, faces, value, left, right, y, layout, ink, paint, number, strong = row == state.caret.row && c == state.caret.column, ground = ground, fill = fill)
            }
        }
        if (chosen != null) {
            val stroke = paints.stroke.apply {
                isAntiAlias = true
                color = colors.primary.toArgb()
                strokeWidth = 2f * scale
            }
            val inside = scale
            skia.drawRRect(org.jetbrains.skia.RRect.makeLTRB(chosen.left + inside, chosen.top + inside, chosen.right - inside, chosen.bottom - inside, 6f * scale - inside), stroke)
        }
        skia.restore()

        // Header, staying at the top once scrolled there, over the row numbers too.
        fill.color = colors.surfaceHighest.toArgb()
        skia.drawRect(Rect.makeLTRB(0f, layout.head, width, layout.top), fill)
        skia.save()
        skia.translate(0f, layout.head)
        skia.clipRect(Rect.makeLTRB(layout.gutter, 0f, width, layout.headerHeight))
        for (c in firstColumn..lastColumn) {
            val head = headOf(state, c, layout, cache, smallCache)
            val said = state.filterSaid(c)
            // What filters it goes under the name, which then moves up for it.
            val middle = if (said.isEmpty()) layout.headerHeight / 2f else layout.headerHeight * 0.36f
            drawValue(skia, cache, faces, state.columnName(c), x0 + head.name.start, x0 + head.name.endInclusive, middle - rh / 2f, layout, if (state.header) foreground else muted, paint, numeric = false, strong = state.header)
            if (said.isNotEmpty()) {
                drawValue(skia, smallCache, small, said, colX(c) + layout.pad, colX(c + 1) - layout.pad, layout.headerHeight * 0.69f - rh / 2f, layout, colors.accentText.toArgb(), paint, numeric = head.right)
            }
            // The sort arrow: lit where the column sorts the rows, with its place where several do; faint under the pointer, to say a click there sorts.
            val at = sort.indexOfFirst { it.column == c }
            if (at >= 0 || c == hovered) {
                drawArrow(x0 + head.arrow.start, middle, layout.icon, if (at >= 0) colors.primary else colors.onSurfaceVariant, up = at < 0 || !sort[at].descending, down = at < 0 || sort[at].descending)
            }
            if (at >= 0 && sort.size > 1) {
                paint.color = colors.accentText.toArgb()
                val place = smallCache.of((at + 1).toString())
                place.blob?.let { skia.drawTextBlob(it, x0 + head.arrow.endInclusive - place.width, baseline(middle - rh / 2f, small), paint) }
            }
            if (c == hovered) {
                // Under the pointer: the funnel that opens its value list, and the edge that drags it wider.
                val w = layout.icon * 0.8f
                val filtered = state.filtered(c)
                drawFunnel(x0 + head.funnel.start + (layout.icon - w) / 2f, middle - w * 7f / 16f, w, if (filtered) colors.primary else colors.onSurfaceVariant, filled = filtered)
                fill.color = colors.outline.toArgb()
                skia.drawRect(Rect.makeLTRB(floor(colX(c + 1)) - hair, layout.headerHeight * 0.25f, floor(colX(c + 1)), layout.headerHeight * 0.75f), fill)
            }
        }
        skia.restore()

        // Row numbers down the left.
        skia.save()
        skia.clipRect(Rect.makeLTRB(0f, layout.top, layout.gutter, height))
        for (row in firstRow..lastRow) {
            // The record's own number in the file, as written: the same row keeps its number sorted or filtered.
            val shaped = smallCache.of((state.recordOf(row) + 1 - state.headerRecords).toString())
            paint.color = muted
            shaped.blob?.let { skia.drawTextBlob(it, layout.gutter - 14f * scale - shaped.width, baseline(rowY(row), small), paint) }
        }
        skia.restore()
    }
}

/** An arrow [size] large from [left], its middle at [middle]: [up], [down], or both ways for a column not sorted yet. */
private fun DrawScope.drawArrow(left: Float, middle: Float, size: Float, colour: Color, up: Boolean, down: Boolean) {
    val x = left + size / 2f
    val reach = size * 0.34f
    val head = if (up && down) size * 0.2f else reach
    fun stroke(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(colour, Offset(x1, y1), Offset(x2, y2), size * 0.09f, androidx.compose.ui.graphics.StrokeCap.Round)
    stroke(x, middle - reach, x, middle + reach)
    for (way in listOfNotNull(if (up) -1f else null, if (down) 1f else null)) {
        val tip = middle + way * reach
        stroke(x, tip, x - head, tip - way * head)
        stroke(x, tip, x + head, tip - way * head)
    }
}

/** The filter's funnel (the Filter icon's shape) [width] wide from [left], [top]: filled where [filled], else outlined. */
private fun DrawScope.drawFunnel(left: Float, top: Float, width: Float, colour: Color, filled: Boolean) {
    val k = width / 16f
    fun x(at: Float) = left + (at - 4f) * k
    fun y(at: Float) = top + (at - 5f) * k
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(x(4f), y(5f))
        lineTo(x(20f), y(5f))
        lineTo(x(13.8f), y(12.4f))
        lineTo(x(13.8f), y(19f))
        lineTo(x(10.2f), y(17.2f))
        lineTo(x(10.2f), y(12.4f))
        close()
    }
    if (filled) drawPath(path, colour)
    else drawPath(path, colour, style = androidx.compose.ui.graphics.drawscope.Stroke(width = maxOf(1f, 1.5f * k)))
}

/**
 * Draws [value] from [left] to [right], against the right where [numeric], in the row at [top]: line breaks shown as ⏎, what
 * does not fit cut off, on [ground], which [fill] paints, where it has one.
 */
private fun drawValue(
    skia: org.jetbrains.skia.Canvas, cache: ShapedCache, faces: CodeFaces, value: String, left: Float, right: Float, top: Float, layout: TableLayout,
    color: Int, paint: Paint, numeric: Boolean, strong: Boolean = false, ground: Int? = null, fill: Paint? = null,
) {
    val room = right - left
    if (room <= 0f) return
    // Only what can show is shaped: a value of a megabyte costs what its first few dozen characters do. The narrowest letters are under half a digit wide.
    val most = (room / (faces.cell * 0.4f)).toInt() + 2
    var shown = if (value.length > most) value.substring(0, most) else value
    if (shown.indexOf('\n') >= 0 || shown.indexOf('\r') >= 0 || shown.indexOf('\t') >= 0) shown = shown.replace("\r\n", "⏎").replace('\n', '⏎').replace('\r', '⏎').replace('\t', '→')
    val shaped = cache.of(shown, strong)
    val blob = shaped.blob ?: return
    // Less than a pixel over is the measures' rounding.
    val clipped = shaped.width > room + 1f
    val x = if (numeric && !clipped) right - shaped.width else left
    val y = top + (layout.rowHeight - faces.lineHeight) / 2f + faces.baseline
    if (ground != null && fill != null) {
        fill.color = ground
        val side = faces.sizePx * 0.23f
        skia.drawRRect(org.jetbrains.skia.RRect.makeLTRB(x - side, y - faces.sizePx * 1.05f, min(right, x + shaped.width) + side, y + faces.sizePx * 0.38f, side), fill)
    }
    paint.color = color
    if (clipped) {
        skia.save()
        skia.clipRect(Rect.makeLTRB(left, top, right, top + layout.rowHeight))
        skia.drawTextBlob(blob, x, y, paint)
        skia.restore()
    } else {
        skia.drawTextBlob(blob, x, y, paint)
    }
}

/** The scrollbars' reading of the table's scroll, as Compose's scrollbars take one. */
private class TableScrollbar(private val state: TableState, private val vertical: Boolean) : ScrollbarAdapter {
    private var content = 0.0
    private var viewport = 0.0
    private var most = 0f

    fun update(content: Float, viewport: Float, most: Float) {
        this.content = content.toDouble()
        this.viewport = viewport.toDouble()
        this.most = most
    }

    override val scrollOffset: Double get() = (if (vertical) state.scrollY else state.scrollX).toDouble()
    override val contentSize: Double get() = max(content, viewport)
    override val viewportSize: Double get() = viewport

    override suspend fun scrollTo(scrollOffset: Double) {
        val to = scrollOffset.toFloat().coerceIn(0f, most)
        if (vertical) state.scrollY = to else state.scrollX = to
    }
}

/** The field the caret's cell is typed into, over the cell: Enter or Tab keeps what was typed and moves on, Esc puts it back. */
@Composable
private fun CellEditor(state: TableState, cell: Cell, layout: TableLayout, faces: CodeFaces, colors: DittoColors, tableFocus: FocusRequester) {
    val density = LocalDensity.current.density
    val focus = remember(cell) { FocusRequester() }
    var value by remember(cell) {
        val text = state.editText
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    val family = remember(faces) { androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.platform.Typeface(faces.typeface)) }
    val column = cell.column.coerceAtMost(state.columns - 1)
    val left = layout.gutter + layout.lefts[column] - state.scrollX
    val top = layout.top + cell.row * layout.rowHeight - state.rowsFrom
    val width = max(layout.lefts[column + 1] - layout.lefts[column], 12 * faces.cell)
    var hadFocus by remember(cell) { mutableStateOf(false) }
    // The program's own menu over the field, at a place in the window while open.
    val place = remember { WindowPlace() }
    var menuAt by remember(cell) { mutableStateOf<IntOffset?>(null) }
    fun put(text: String) {
        val at = value.selection
        value = TextFieldValue(value.text.replaceRange(at.min, at.max, text), TextRange(at.min + text.length))
        state.editText = value.text
    }
    menuAt?.let { at ->
        val clipboard = state.editor.clipboard
        val chosen = value.text.substring(value.selection.min, value.selection.max)
        PopupMenu(
            listOf(
                MenuItem("Cut".loc, shortcut = keys("Ctrl+X"), icon = DittoIcons.ContentCut, enabled = chosen.isNotEmpty()) { clipboard.text = chosen; put("") },
                MenuItem("Copy".loc, shortcut = keys("Ctrl+C"), icon = DittoIcons.ContentCopy, enabled = chosen.isNotEmpty()) { clipboard.text = chosen },
                MenuItem("Paste".loc, shortcut = keys("Ctrl+V"), icon = DittoIcons.ContentPaste) { clipboard.read { clipboard.text?.let(::put) } },
                MenuItem("Select all".loc, shortcut = keys("Ctrl+A")) { value = value.copy(selection = TextRange(0, value.text.length)) },
            ),
            onDismiss = {
                menuAt = null
                focus.requestFocus()
            },
            at = at,
        )
    }
    // Keys typed before the field took the keyboard reach the table, which adds them to the text.
    LaunchedEffect(state.editText) { if (state.editText != value.text) value = TextFieldValue(state.editText, TextRange(state.editText.length)) }
    LaunchedEffect(cell) { focus.requestFocus() }
    fun finish(commit: Boolean, next: Cell?) {
        state.editText = value.text
        state.stopEditing(commit)
        next?.let { state.select(it) }
        tableFocus.requestFocus()
    }
    BasicTextField(
        value, { value = it; state.editText = it.text },
        Modifier.offset(x = (left / density).dp, y = (top / density).dp)
            .size(width = (width / density).dp, height = (layout.rowHeight / density).dp)
            .background(colors.surfaceLowest, RoundedCornerShape(6.dp))
            .border(2.dp, colors.primary, RoundedCornerShape(6.dp))
            .padding(horizontal = (layout.pad / density).dp)
            .windowPlace(place)
            // Its right click opens the program's menu, not the one each platform draws in a look of its own.
            .pointerInput(cell) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Press || !event.buttons.isSecondaryPressed || event.buttons.isPrimaryPressed) continue
                        menuAt = place.at(event.changes.first().position)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
            .wrapContentHeight()
            .focusRequester(focus)
            .onFocusChanged {
                // Leaving the field (a click elsewhere) keeps what was typed, as spreadsheets do; not the first report, before it has the keys.
                if (it.isFocused) hadFocus = true
                else if (hadFocus && menuAt == null && state.editing == cell) { state.editText = value.text; state.stopEditing(commit = true) }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    // Alt+Enter breaks the line in the cell, as spreadsheets have it.
                    (event.key == Key.Enter || event.key == Key.NumPadEnter) && event.isAltPressed -> {
                        val at = value.selection
                        val text = value.text.replaceRange(at.min, at.max, "\n")
                        value = TextFieldValue(text, TextRange(at.min + 1))
                        state.editText = text
                        true
                    }
                    event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                        finish(true, cell.copy(row = cell.row + if (event.isShiftPressed) -1 else 1))
                        true
                    }
                    event.key == Key.Tab -> {
                        finish(true, cell.copy(column = cell.column + if (event.isShiftPressed) -1 else 1))
                        true
                    }
                    event.key == Key.Escape -> {
                        finish(false, null)
                        true
                    }
                    else -> false
                }
            },
        textStyle = TextStyle(fontFamily = family, fontSize = (faces.sizePx / density).sp, color = colors.onSurface, lineHeight = (faces.lineHeight / density).sp),
        cursorBrush = SolidColor(colors.primary),
        singleLine = '\n' !in value.text,
    )
}
