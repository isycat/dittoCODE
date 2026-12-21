package ditto.ide.csv

import ditto.ide.code.codePointText
import ditto.ide.code.nanoTime
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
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
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed as pointerShift
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ditto.ide.code.CodeFaces
import ditto.ide.code.CodeTheme
import ditto.ide.code.CodeThemes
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
import toolkit.text.loc
import toolkit.ui.TextInput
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
    private val shaped = LinkedHashMap<String, ShapedText>()
    private val bold = HashMap<String, ShapedText>()

    fun of(text: String, strong: Boolean = false): ShapedText =
        if (strong) bold.getOrPut(text) { faces.shape(text, bold = true, italic = false) } else plain(text)

    private fun plain(text: String): ShapedText {
        shaped.remove(text)?.let { return it.also { kept -> shaped[text] = kept } }
        val made = faces.shape(text, bold = false, italic = false)
        shaped[text] = made
        if (shaped.size > LIMIT) {
            val eldest = shaped.entries.iterator().next()
            eldest.value.close()
            shaped.remove(eldest.key)
        }
        return made
    }

    override fun close() {
        shaped.values.forEach { it.close() }
        shaped.clear()
        bold.values.forEach { it.close() }
        bold.clear()
    }

    companion object {
        const val LIMIT = 4096
    }
}

/** Where the table's parts lie, in pixels, as last drawn. */
private class TableLayout(
    val rowHeight: Float, val headerHeight: Float, val filterHeight: Float, val gutter: Float, val pad: Float,
    /** Where each column begins, from the left of the cells, and one more for where the last ends. */
    val lefts: FloatArray,
) {
    val top: Float get() = headerHeight + filterHeight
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
    val wanted = CodeThemes.withChosenFamily(theme.font ?: DEFAULT_FONT)
    val faces = remember(wanted, density) {
        val pixels = if (wanted.lineHeightPixels) wanted.lineSpacing * density else null
        CodeFaces(wanted.families, wanted.size * density, wanted.ligatures, if (wanted.lineHeightPixels) 1f else wanted.lineSpacing, pixels)
    }
    val cache = remember(faces) { ShapedCache(faces) }
    val paints = remember { TablePaints() }
    DisposableEffect(faces) { onDispose { cache.close(); faces.close() } }
    val palette = theme.palette
    val colors = Theme.colors
    TableRowsRunner(state)
    val work = rememberCoroutineScope()

    val pad = 6f * density
    val rowHeight = ceil(faces.lineHeight + 6f * density)
    val headerHeight = ceil(faces.lineHeight + 10f * density)
    val filterHeight = if (state.filtering) ceil(28f * density) else 0f
    var viewWidth by remember { mutableStateOf(0f) }
    var viewHeight by remember { mutableStateOf(0f) }
    val columns = state.columns
    val fitted = state.fitted
    val lefts = FloatArray(columns + 1).also {
        for (c in 0 until columns) it[c + 1] = it[c] + (state.widths[c] ?: fittedWidth(state, c, faces, pad))
    }
    val rowCount = state.rowCount
    val gutter = ceil((maxOf(1, state.index.size - state.headerRecords).toString().length + 2) * faces.cell)
    val layout = TableLayout(rowHeight, headerHeight, filterHeight, gutter, pad, lefts)
    val bodyHeight = max(0f, viewHeight - layout.top)
    val bodyWidth = max(0f, viewWidth - gutter)
    val maxY = max(0f, rowCount * rowHeight - bodyHeight + rowHeight)
    val maxX = max(0f, layout.contentWidth - bodyWidth + pad)
    if (state.scrollY > maxY) state.scrollY = maxY
    if (state.scrollX > maxX) state.scrollX = maxX
    // The rows in sight may hold more values than the sample did: the table widens to show them.
    val firstShown = floor(state.scrollY / rowHeight).toInt().coerceAtLeast(0)
    val lastShown = min(rowCount - 1, floor((state.scrollY + bodyHeight) / rowHeight).toInt())
    LaunchedEffect(firstShown, lastShown, state.structure, state.editor.revision) { if (lastShown >= firstShown) state.seen(firstShown, lastShown) }
    var hovered by remember { mutableStateOf(-1) }
    var menu by remember { mutableStateOf<TableMenuAt?>(null) }
    var valueList by remember { mutableStateOf<ValueListAt?>(null) }
    val place = remember { WindowPlace() }

    // The caret brought into view each time it moves by the keyboard or a click.
    LaunchedEffect(state.reveals, viewHeight, viewWidth) {
        if (viewHeight == 0f) return@LaunchedEffect
        val top = state.caret.row * rowHeight
        if (top < state.scrollY) state.scrollY = top
        else if (top + rowHeight > state.scrollY + bodyHeight) state.scrollY = min(maxY, top + rowHeight - bodyHeight)
        val c = state.caret.column.coerceAtMost(columns - 1)
        val left = lefts[c]
        val right = lefts[c + 1]
        if (left < state.scrollX) state.scrollX = left
        else if (right > state.scrollX + bodyWidth) state.scrollX = min(maxX, right - bodyWidth)
    }

    BoxWithConstraints(modifier.background(palette.background)) {
        viewWidth = constraints.maxWidth.toFloat()
        viewHeight = constraints.maxHeight.toFloat()
        LaunchedEffect(takeKeys) { if (takeKeys > 0 && state.editing == null) focusRequester.requestFocus() }
        var pointerIcon by remember { mutableStateOf(PointerIcon.Default) }
        Box(
            Modifier.fillMaxSize()
                .focusRequester(focusRequester)
                .tableInput(state) {
                    // The caret's cell where it shows, for the input method's candidates.
                    val shown = currentLayout(state, faces, pad, density)
                    if (state.rowCount == 0) null else {
                        val c = state.caret.column.coerceIn(0, shown.lefts.size - 2)
                        val left = shown.gutter + shown.lefts[c] - state.scrollX
                        val top = shown.top + state.caret.row * shown.rowHeight - state.scrollY
                        androidx.compose.ui.geometry.Rect(left, top, shown.gutter + shown.lefts[c + 1] - state.scrollX, top + shown.rowHeight)
                    }
                }
                .focusable()
                .onKeyEvent { event -> onKey(event) || tableKey(state, event, (bodyHeight / rowHeight).toInt().coerceAtLeast(1), work) }
                .pointerHoverIcon(pointerIcon)
                .windowPlace(place)
                .pointerInput(state, layout.rowHeight, layout.gutter, layout.top) {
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
                            val shown = currentLayout(state, faces, pad, density)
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
                                        val inHeader = point.y < shown.headerHeight && point.x >= shown.gutter
                                        pointerIcon = if (inHeader && edgeAt(state, shown, point.x) >= 0) widgetPlatform.acrossPointer else PointerIcon.Default
                                        hovered = if (inHeader) shown.columnAt(point.x - shown.gutter + state.scrollX) else -1
                                    }
                                }
                                PointerEventType.Press -> {
                                    if (event.buttons.isSecondaryPressed) {
                                        // A right-click's menu: a column name's, or a cell's, the cell selected first where it is not.
                                        focusRequester.requestFocus()
                                        state.stopEditing(commit = true)
                                        if (point.y < shown.headerHeight && point.x >= shown.gutter) {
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
                                    val edge = if (point.y < shown.headerHeight) edgeAt(state, shown, point.x) else -1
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
                                    if (point.y < shown.headerHeight && point.x >= shown.gutter) {
                                        val at = point.x - shown.gutter + state.scrollX
                                        val column = shown.columnAt(at)
                                        val funnelRight = funnelRight(state, column, shown.lefts[column + 1], faces, shown)
                                        val nameRight = shown.lefts[column] + shown.pad + cache.of(state.columnName(column), strong = state.header).width
                                        val funnelShown = state.filtered(column) || nameRight <= funnelRight - funnelWidth(faces) - shown.pad / 2f
                                        if (funnelShown && at in funnelRight - funnelWidth(faces)..funnelRight && funnelFits(shown.lefts[column], funnelRight, faces, shown)) {
                                            // The funnel opens the column's value list, under it.
                                            valueList = ValueListAt(column, place.at(Offset(shown.gutter + funnelRight - funnelWidth(faces) - state.scrollX, shown.headerHeight)))
                                        } else if (shown.lefts[column + 1] - at <= sortRoom(faces, shown)) {
                                            // The arrow at a name's right sorts by its column: up, down, then as written; Shift held adds it to the columns sorted by.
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
                                        val row = ((point.y - shown.top + state.scrollY) / shown.rowHeight).toInt()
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
                    drawTable(state, layout, faces, cache, paints, theme, colors.accent, hovered)
                },
        )
        if (state.filtering) FilterFields(state, layout, viewWidth)
        menu?.let { shownMenu ->
            TableMenu(state, shownMenu, work, openValues = { column -> valueList = ValueListAt(column, shownMenu.at) }) {
                menu = null
                focusRequester.requestFocus()
            }
        }
        valueList?.let { list -> ValueList(state, list) { valueList = null; focusRequester.requestFocus() } }
        state.editing?.let { cell -> CellEditor(state, cell, layout, faces, theme, focusRequester) }
        VerticalScrollbar(
            remember(state) { TableScrollbar(state, vertical = true) }.also { it.update(rowCount * rowHeight + rowHeight, bodyHeight, maxY) },
            Modifier.align(Alignment.TopEnd).fillMaxHeight().padding(top = (layout.top / density).dp, bottom = 10.dp).padding(horizontal = 1.dp),
        )
        HorizontalScrollbar(
            remember(state) { TableScrollbar(state, vertical = false) }.also { it.update(layout.contentWidth + pad, bodyWidth, maxX) },
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = (gutter / density).dp, end = 10.dp).padding(vertical = 1.dp),
        )
    }
}

private const val DOUBLE_CLICK_MS = 400L

/**
 * Where the funnel in [column]'s name ends, its column's right edge at [right] (from the table's left): left of the sort
 * arrow, and of its place in the order where the rows sort by several columns.
 */
private fun funnelRight(state: TableState, column: Int, right: Float, faces: CodeFaces, layout: TableLayout): Float {
    val at = state.sort.indexOfFirst { it.column == column }
    val digits = if (at >= 0 && state.sort.size > 1) (at + 1).toString().length else 0
    return right - sortRoom(faces, layout) + layout.pad - (if (digits > 0) digits * faces.cell + layout.pad / 2f else 0f)
}

/** How wide [column] is fitted to its values: its name's funnel beside them where it filters the rows. */
private fun fittedWidth(state: TableState, column: Int, faces: CodeFaces, pad: Float): Float =
    state.fittedChars(column) * faces.cell + 2 * pad

/** How wide a column name's funnel is. */
private fun funnelWidth(faces: CodeFaces): Float = faces.cell * 1.6f

/** Whether a funnel ending at [funnelRight] fits in the column from [left], beside some of its name. */
private fun funnelFits(left: Float, funnelRight: Float, faces: CodeFaces, layout: TableLayout): Boolean = funnelRight - funnelWidth(faces) >= left + layout.pad

/** How far in from a column name's right edge a click sorts by it: the arrow's room. */
private fun sortRoom(faces: CodeFaces, layout: TableLayout): Float = faces.cell * 2 + layout.pad

/** The paints a table draws with, made once. */
private class TablePaints {
    val text = Paint().apply { isAntiAlias = true }
    val fill = Paint()
    val stroke = Paint().apply { mode = org.jetbrains.skia.PaintMode.STROKE }
}

/** The layout as the pointer finds it: the composed one's measures, read again for widths dragged since. */
private fun currentLayout(state: TableState, faces: CodeFaces, pad: Float, density: Float): TableLayout {
    val lefts = FloatArray(state.columns + 1)
    for (c in 0 until state.columns) lefts[c + 1] = lefts[c] + (state.widths[c] ?: fittedWidth(state, c, faces, pad))
    val rowHeight = ceil(faces.lineHeight + 6f * density)
    val headerHeight = ceil(faces.lineHeight + 10f * density)
    val filterHeight = if (state.filtering) ceil(28f * density) else 0f
    val gutter = ceil((maxOf(1, state.index.size - state.headerRecords).toString().length + 2) * faces.cell)
    return TableLayout(rowHeight, headerHeight, filterHeight, gutter, pad, lefts)
}

private fun scrollBy(state: TableState, dx: Float, dy: Float, maxX: Float, maxY: Float) {
    state.scrollX = (state.scrollX + dx).coerceIn(0f, maxX)
    state.scrollY = (state.scrollY + dy).coerceIn(0f, maxY)
}

/** The cell under [point], or null off the cells. */
private fun cellAt(state: TableState, layout: TableLayout, point: Offset): Cell? {
    if (state.rowCount == 0) return null
    val row = floor((point.y - layout.top + state.scrollY) / layout.rowHeight).toInt().coerceIn(0, state.rowCount - 1)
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
        control && event.key == Key.F -> state.showFind(true)
        control && event.key == Key.R -> state.showFind(true, replace = true)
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
            state.anchor != state.caret -> state.select(caret)
            else -> return false
        }
        event.isAltPressed -> return false
        else -> {
            // A character typed starts typing into the cell, over what it held, as spreadsheets do.
            val code = event.utf16CodePoint
            if (code < 32 || code in 0x7F..0x9F) return false
            state.startEditing(codePointText(code))
        }
    }
    return true
}

/** Draws the cells in sight, the header over them, the row numbers beside them. */
private fun DrawScope.drawTable(state: TableState, layout: TableLayout, faces: CodeFaces, cache: ShapedCache, paints: TablePaints, theme: CodeTheme, accent: Color, hovered: Int) {
    val palette = theme.palette
    val width = size.width
    val height = size.height
    val rowCount = state.rowCount
    val rh = layout.rowHeight
    val firstRow = floor(state.scrollY / rh).toInt().coerceAtLeast(0)
    val lastRow = min(rowCount - 1, floor((state.scrollY + height - layout.top) / rh).toInt())
    val firstColumn = layout.columnAt(state.scrollX)
    val lastColumn = layout.columnAt(state.scrollX + width - layout.gutter)
    val rows = state.rows
    val (from, to) = state.selected
    val sort = state.sort
    val foreground = palette.foreground.toArgb()
    val muted = palette.lineNumber.toArgb()
    val grid = palette.indentGuide.copy(alpha = 0.6f).toArgb()
    val paint = paints.text
    val fill = paints.fill
    drawIntoCanvas { canvas ->
        val skia = canvas.skiaCanvas
        val x0 = layout.gutter - state.scrollX
        fun colX(c: Int) = x0 + layout.lefts[c]
        fun rowY(r: Int) = layout.top + r * rh - state.scrollY

        // Cells.
        skia.save()
        skia.clipRect(Rect.makeLTRB(layout.gutter, layout.top, width, height))
        for (row in firstRow..lastRow) {
            val record = state.recordOf(row)
            val values = state.index.values(record)
            val y = rowY(row)
            if (row == state.caret.row) {
                fill.color = palette.caretRow.toArgb()
                skia.drawRect(Rect.makeLTRB(layout.gutter, y, width, y + rh), fill)
            }
            for (c in firstColumn..lastColumn) {
                val left = colX(c)
                val right = colX(c + 1)
                val selected = row in from.row..to.row && c in from.column..to.column && (from != to)
                val found = rows != null && rows.matches.isNotEmpty() && rows.matches(record, c)
                if (selected || found) {
                    fill.color = (if (selected) palette.selection else palette.searchMatch).toArgb()
                    skia.drawRect(Rect.makeLTRB(left, y, right, y + rh), fill)
                }
                if (row == state.caret.row && c == state.caret.column && state.composing.isNotEmpty()) {
                    // Text an input method is composing shows over the cell's value, underlined, as it will type over it.
                    fill.color = palette.background.toArgb()
                    skia.drawRect(Rect.makeLTRB(left, y, right, y + rh), fill)
                    val shaped = cache.of(state.composing)
                    val textX = left + layout.pad
                    paint.color = foreground
                    shaped.blob?.let { skia.drawTextBlob(it, textX, y + (rh - faces.lineHeight) / 2f + faces.baseline, paint) }
                    fill.color = foreground
                    val underline = y + (rh - faces.lineHeight) / 2f + faces.baseline + 2f
                    skia.drawRect(Rect.makeLTRB(textX, underline, min(right - layout.pad, textX + shaped.width), underline + 1f), fill)
                    continue
                }
                val value = values.getOrNull(c) ?: continue
                if (value.isEmpty()) continue
                drawValue(skia, cache, faces, value, left, right, y, layout, if (selected) (palette.selectionForeground ?: palette.foreground).toArgb() else foreground, paint, state.numeric.getOrElse(c) { false } && value.trim().toDoubleOrNull() != null)
            }
            fill.color = grid
            skia.drawRect(Rect.makeLTRB(layout.gutter, y + rh - 1f, width, y + rh), fill)
        }
        // Column lines down the cells.
        fill.color = grid
        for (c in firstColumn..lastColumn + 1) {
            if (c > state.columns) break
            val x = floor(colX(c))
            skia.drawRect(Rect.makeLTRB(x - 1f, layout.top, x, min(height, rowY(rowCount))), fill)
        }
        // The caret's cell, outlined.
        if (rowCount > 0) {
            val c = state.caret.column.coerceAtMost(state.columns - 1)
            val y = rowY(state.caret.row)
            val stroke = paints.stroke.apply {
                color = accent.toArgb()
                strokeWidth = 2f * (rh / (faces.lineHeight + 6f)).coerceAtLeast(1f)
            }
            skia.drawRect(Rect.makeLTRB(colX(c) + 0.5f, y + 0.5f, colX(c + 1) - 1.5f, y + rh - 1.5f), stroke)
        }
        skia.restore()

        // Header, staying at the top.
        fill.color = palette.gutter.toArgb()
        skia.drawRect(Rect.makeLTRB(0f, 0f, width, layout.top), fill)
        skia.save()
        skia.clipRect(Rect.makeLTRB(layout.gutter, 0f, width, layout.headerHeight))
        for (c in firstColumn..lastColumn) {
            val left = colX(c)
            val right = colX(c + 1)
            if (c in from.column..to.column) {
                fill.color = palette.caretRow.toArgb()
                skia.drawRect(Rect.makeLTRB(left, 0f, right, layout.headerHeight), fill)
            }
            val name = state.columnName(c)
            val sortAt = sort.indexOfFirst { it.column == c }
            val sorted = sortAt >= 0
            // The sort arrow: lit where the column sorts the rows, faint under the pointer, to say a click there sorts.
            // Sorted by several columns, each arrow has its place in the order before it, the name making room for it.
            val showsArrow = sorted || c == hovered
            val arrow = if (showsArrow) cache.of(if (!sorted) "↕" else if (sort[sortAt].descending) "↓" else "↑") else null
            val place = if (sorted && sort.size > 1) cache.of((sortAt + 1).toString()) else null
            val arrowX = right - layout.pad - (arrow?.width ?: 0f)
            var nameRight = if (place != null) min(right - sortRoom(faces, layout) + layout.pad, arrowX - place.width - layout.pad / 2f) else right - sortRoom(faces, layout) + layout.pad
            // The funnel: lit where the column filters the rows, faint under the pointer, to say a click there filters.
            val filtered = state.filtered(c)
            val funnelRight = funnelRight(state, c, layout.lefts[c + 1], faces, layout) + x0
            // Under the pointer it shows only beside the whole name, never over it; filtering, its column is fitted with room for it.
            val nameFits = filtered || left + layout.pad + cache.of(name, strong = state.header).width <= funnelRight - funnelWidth(faces) - layout.pad / 2f
            if ((filtered || c == hovered) && nameFits && funnelFits(left, funnelRight, faces, layout)) {
                val w = funnelWidth(faces)
                nameRight = min(nameRight, funnelRight - w - layout.pad / 2f)
                drawFunnel(funnelRight - w, (layout.headerHeight - w * 14f / 16f) / 2f, w, if (filtered) accent else palette.lineNumber, filled = filtered)
            }
            drawValue(skia, cache, faces, name, left, nameRight, (layout.headerHeight - rh) / 2f, layout, if (state.header) foreground else muted, paint, numeric = false, strong = state.header)
            if (arrow != null) {
                paint.color = if (sorted) accent.toArgb() else muted
                val baseline = (layout.headerHeight - rh) / 2f + (rh - faces.lineHeight) / 2f + faces.baseline
                arrow.blob?.let { skia.drawTextBlob(it, arrowX, baseline, paint) }
                place?.blob?.let { skia.drawTextBlob(it, arrowX - place.width, baseline, paint) }
            }
            fill.color = grid
            skia.drawRect(Rect.makeLTRB(floor(right) - 1f, 0f, floor(right), layout.headerHeight), fill)
        }
        skia.restore()
        fill.color = palette.indentGuide.toArgb()
        skia.drawRect(Rect.makeLTRB(0f, layout.top - 1f, width, layout.top), fill)

        // Row numbers down the left.
        fill.color = palette.gutter.toArgb()
        skia.drawRect(Rect.makeLTRB(0f, layout.top, layout.gutter, height), fill)
        skia.save()
        skia.clipRect(Rect.makeLTRB(0f, layout.top, layout.gutter, height))
        for (row in firstRow..lastRow) {
            val y = rowY(row)
            // The record's own number in the file, as written: the same row keeps its number sorted or filtered.
            val number = (state.recordOf(row) + 1 - state.headerRecords).toString()
            val shaped = cache.of(number)
            paint.color = (if (row in from.row..to.row) palette.lineNumberCaret else palette.lineNumber).toArgb()
            shaped.blob?.let { skia.drawTextBlob(it, layout.gutter - faces.cell - shaped.width, y + (rh - faces.lineHeight) / 2f + faces.baseline, paint) }
        }
        skia.restore()
        fill.color = palette.indentGuide.toArgb()
        skia.drawRect(Rect.makeLTRB(layout.gutter - 1f, 0f, layout.gutter, height), fill)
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

/** Draws [value] in its cell from [left] to [right] at the row's top [top]: line breaks shown as ⏎, clipped to the cell. */
private fun drawValue(
    skia: org.jetbrains.skia.Canvas, cache: ShapedCache, faces: CodeFaces, value: String, left: Float, right: Float, top: Float, layout: TableLayout,
    color: Int, paint: Paint, numeric: Boolean, strong: Boolean = false,
) {
    val room = right - left - 2 * layout.pad
    if (room <= 0f) return
    // Only what can show is shaped: a value of a megabyte costs what its first few dozen characters do.
    val most = (room / faces.cell).toInt() + 2
    var shown = if (value.length > most) value.substring(0, most) else value
    if (shown.indexOf('\n') >= 0 || shown.indexOf('\r') >= 0 || shown.indexOf('\t') >= 0) shown = shown.replace("\r\n", "⏎").replace('\n', '⏎').replace('\r', '⏎').replace('\t', '→')
    val shaped = cache.of(shown, strong)
    val blob = shaped.blob ?: return
    val clipped = shaped.width > room
    val x = if (numeric && !clipped) right - layout.pad - shaped.width else left + layout.pad
    val y = top + (layout.rowHeight - faces.lineHeight) / 2f + faces.baseline
    paint.color = color
    if (clipped) {
        skia.save()
        skia.clipRect(Rect.makeLTRB(left, top, right - layout.pad, top + layout.rowHeight))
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

/** What a filter field takes, said as the pointer rests on it ([CellFilter]). */
private const val FILTER_TIP = "Contains text · !text not · ^begins · ends$ · * and ? wildcards · = != > < >= <= · =  empty · a..b between · /regex/ · & and · | or"

/** A field under each column's name in sight, filtering the rows by what is typed in it. */
@Composable
private fun FilterFields(state: TableState, layout: TableLayout, viewWidth: Float) {
    val density = LocalDensity.current.density
    val first = layout.columnAt(state.scrollX)
    val last = layout.columnAt(state.scrollX + viewWidth - layout.gutter)
    Box(Modifier.fillMaxWidth().offset(y = (layout.headerHeight / density).dp).size(width = (viewWidth / density).dp, height = (layout.filterHeight / density).dp)) {
        for (c in first..last) {
            val left = layout.gutter + layout.lefts[c] - state.scrollX
            val width = layout.lefts[c + 1] - layout.lefts[c]
            if (left + width <= layout.gutter) continue
            Box(Modifier.offset(x = (left / density).dp).size(width = (width / density).dp, height = (layout.filterHeight / density).dp).padding(2.dp)) {
                val typed = state.filters[c] ?: ""
                // What it filters by, as the pointer rests on it: why it does not read, where it does not.
                val error = remember(typed) { CellFilter.read(typed).error }
                toolkit.ui.Tip(error ?: FILTER_TIP.loc) {
                    TextInput(
                        typed, { text -> if (text.isEmpty()) state.filters.remove(c) else state.filters[c] = text },
                        placeholder = "Filter".loc, live = true, style = Theme.type.small,
                        onEscape = { state.filters.remove(c) },
                    )
                }
            }
        }
    }
}

/** The field the caret's cell is typed into, over the cell: Enter or Tab keeps what was typed and moves on, Esc puts it back. */
@Composable
private fun CellEditor(state: TableState, cell: Cell, layout: TableLayout, faces: CodeFaces, theme: CodeTheme, tableFocus: FocusRequester) {
    val density = LocalDensity.current.density
    val focus = remember(cell) { FocusRequester() }
    var value by remember(cell) {
        val text = state.editText
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    val family = remember(faces) { androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.platform.Typeface(CodeFaces.find(listOf(faces.family) + CodeFaces.FALLBACK).regular)) }
    val palette = theme.palette
    val column = cell.column.coerceAtMost(state.columns - 1)
    val left = layout.gutter + layout.lefts[column] - state.scrollX
    val top = layout.top + cell.row * layout.rowHeight - state.scrollY
    val width = max(layout.lefts[column + 1] - layout.lefts[column], 12 * faces.cell)
    var hadFocus by remember(cell) { mutableStateOf(false) }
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
            .background(palette.background)
            .border(2.dp, Theme.colors.accent)
            .padding(horizontal = (layout.pad / density).dp - 1.dp)
            .focusRequester(focus)
            .onFocusChanged {
                // Leaving the field (a click elsewhere) keeps what was typed, as spreadsheets do; not the first report, before it has the keys.
                if (it.isFocused) hadFocus = true
                else if (hadFocus && state.editing == cell) { state.editText = value.text; state.stopEditing(commit = true) }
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
        textStyle = TextStyle(fontFamily = family, fontSize = (faces.sizePx / density).sp, color = palette.foreground, lineHeight = (faces.lineHeight / density).sp),
        cursorBrush = SolidColor(palette.caret),
        singleLine = '\n' !in value.text,
    )
}
