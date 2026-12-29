package ditto.ide.markdown

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import ditto.commonmark.node.Node
import ditto.ide.code.ScrollLane
import org.jetbrains.skia.Paint

/**
 * The blocks a Markdown view lists, by what keeps each ([keys]), the source lines each stands for ([spans]) and the line
 * each starts on, which only a tick asks for ([firsts]).
 */
internal class LaneBlocks(val keys: List<Any>, private val spans: IntArray, firsts: () -> IntArray) {
    private val first by lazy(LazyThreadSafetyMode.NONE, firsts)
    private val prefix = IntArray(spans.size + 1).also { p ->
        var sum = 0
        for (i in spans.indices) {
            sum += spans[i]
            p[i + 1] = sum
        }
    }

    val count: Int get() = keys.size

    val totalLines: Int get() = prefix[spans.size]

    fun lines(index: Int): Int = spans[index]

    fun linesBefore(index: Int): Int = prefix[index.coerceIn(0, spans.size)]

    fun first(index: Int): Int = first[index]

    fun last(index: Int): Int = first[index] + spans[index] - 1

    /** First block index whose [last] line is `>= line`, or [count] if past the end. */
    fun indexOfLine(line: Int): Int {
        var low = 0
        var high = spans.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (last(mid) < line) low = mid + 1 else high = mid
        }
        return low
    }

    companion object {
        val NONE = LaneBlocks(emptyList(), IntArray(0)) { IntArray(0) }

        /** [nodes], kept by [key], their source from [start] to [end] (offsets), on the lines [lineOf] gives. */
        fun of(nodes: List<Node>, key: (Int) -> Any, start: (Int) -> Int?, end: (Int) -> Int?, lineOf: (Int) -> Int): LaneBlocks {
            val first = IntArray(nodes.size)
            val spans = IntArray(nodes.size)
            var line = 0
            for (i in nodes.indices) {
                first[i] = start(i)?.let(lineOf) ?: line
                val last = maxOf(first[i], end(i)?.let { lineOf(maxOf(0, it - 1)) } ?: first[i])
                spans[i] = last - first[i] + 1
                line = last + 1
            }
            return LaneBlocks(List(nodes.size, key), spans) { first }
        }
    }
}

/** A tick on a Markdown view's scrollbar at source line [line], in [colour]. */
internal data class LaneTick(val line: Int, val colour: Color)

/**
 * The scrollbar over a Markdown view's right edge, drawn and worked as the code view's ([ScrollLane]): the thumb drags,
 * the track beside it scrolls there, a tick goes to what it marks. The list lays out only the blocks near the view, so
 * the document's height is every block laid out so far at its own height and each other at its lines' share of it, as
 * tall as a line has stood in those laid out: the thumb's size settles as the document is read and never jumps by much.
 */
@Stable
internal class MarkdownScrollbar(val list: LazyListState) {
    var blocks: LaneBlocks = LaneBlocks.NONE
        set(value) {
            if (field === value) return
            val prevCount = field.count
            if (measured.isNotEmpty()) {
                // What was laid out of the blocks kept stays known.
                // Common case on typing/gap moves: every measured block stayed at its index or shifted by count delta.
                val delta = value.count - prevCount
                var fast = true
                for ((key, prev) in measured) {
                    val idx = prev.index
                    val matched = (idx in 0 until value.count && value.keys[idx] == key) ||
                        (delta != 0 && idx + delta in 0 until value.count && value.keys[idx + delta] == key)
                    if (!matched) {
                        fast = false
                        break
                    }
                }
                if (fast) {
                    measuredHeight = 0f
                    measuredLines = 0
                    for ((key, prev) in measured) {
                        val idx = prev.index
                        val at = if (idx in 0 until value.count && value.keys[idx] == key) idx else idx + delta
                        val lines = value.lines(at)
                        if (prev.index != at || prev.lines != lines) {
                            prev.index = at
                            prev.lines = lines
                            measuredDirty = true
                        }
                        measuredHeight += prev.height
                        measuredLines += lines
                    }
                } else {
                    val kept = HashMap<Any, Measured>(measured.size * 2)
                    measuredHeight = 0f
                    measuredLines = 0
                    for (i in 0 until value.count) {
                        val key = value.keys[i]
                        measured[key]?.let { prev ->
                            val lines = value.lines(i)
                            kept[key] = Measured(i, prev.height, lines)
                            measuredHeight += prev.height
                            measuredLines += lines
                        }
                    }
                    measured = kept
                    measuredDirty = true
                }
            }
            field = value
        }
    var ticks: List<LaneTick> = emptyList()
    var palette: ditto.ide.code.EditorPalette? = null
    /** Told of a click on a tick, with its line. */
    var onTick: (Int) -> Unit = {}
    /** A line's height when no block has been laid out yet, in pixels. */
    var lineHeight = 20f
    var density = 1f

    private class Measured(var index: Int, var height: Float, var lines: Int)

    private var measured = HashMap<Any, Measured>()
    private var measuredHeight = 0f
    private var measuredLines = 0
    private var measuredWidth = -1
    private var measuredDirty = false
    private var measuredIndices = IntArray(0)
    private var measuredPrefixH = FloatArray(1)
    private var measuredPrefixL = IntArray(1)
    private val paint = Paint().apply { isAntiAlias = true }

    // Where the thumb was grabbed, from its top; below nought while it is not held.
    private var grab = -1f
        set(value) {
            field = value
            lit = if (value >= 0f) ScrollLane.HELD else ScrollLane.REST
        }

    /** How the thumb is lit ([ScrollLane.REST], [ScrollLane.HOVER], [ScrollLane.HELD]). */
    var lit by androidx.compose.runtime.mutableIntStateOf(ScrollLane.REST)
        private set

    private fun onThumb(x: Float, y: Float, g: Geometry): Boolean {
        if (!onLane(x, g)) return false
        val (top, height) = ScrollLane.thumb(g.view, g.total, g.scrolled, density)
        return y in top..top + height
    }

    /** What the pointer shows over the lane; null off it, where the view's own shows. */
    var icon by mutableStateOf<PointerIcon?>(null)
        private set

    private class Geometry(val view: Float, val total: Float, val scrolled: Float, val width: Float)

    private fun syncMeasured() {
        if (!measuredDirty) return
        measuredDirty = false
        val n = measured.size
        val idx = IntArray(n)
        val sorted = ArrayList<Measured>(n)
        for (m in measured.values) sorted += m
        sorted.sortBy { it.index }
        val ph = FloatArray(n + 1)
        val pl = IntArray(n + 1)
        for (k in 0 until n) {
            val m = sorted[k]
            idx[k] = m.index
            ph[k + 1] = ph[k] + m.height
            pl[k + 1] = pl[k] + m.lines
        }
        measuredIndices = idx
        measuredPrefixH = ph
        measuredPrefixL = pl
    }

    /** Sum of block heights strictly before [index], in O(log measured) via prefix sums. */
    private fun heightBefore(index: Int, perLine: Float): Float {
        if (index <= 0) return 0f
        syncMeasured()
        val idx = measuredIndices
        var low = 0
        var high = idx.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (idx[mid] < index) low = mid + 1 else high = mid
        }
        val unmeasuredLines = blocks.linesBefore(index) - measuredPrefixL[low]
        return measuredPrefixH[low] + unmeasuredLines * perLine
    }

    /** Takes the heights of the blocks laid out now, then the view's height, the document's and how far it is scrolled. */
    private fun geometry(): Geometry? {
        val info = list.layoutInfo
        val blocks = blocks
        if (blocks.count == 0 || info.totalItemsCount != blocks.count) return null
        // At another width every block stands at another height.
        if (info.viewportSize.width != measuredWidth) {
            measured.clear()
            measuredHeight = 0f
            measuredLines = 0
            measuredWidth = info.viewportSize.width
            measuredDirty = true
        }
        for (item in info.visibleItemsInfo) {
            val idx = item.index
            val key = blocks.keys.getOrNull(idx) ?: continue
            val h = item.size.toFloat()
            val lines = blocks.lines(idx)
            val prev = measured[key]
            if (prev == null) {
                measured[key] = Measured(idx, h, lines)
                measuredHeight += h
                measuredLines += lines
                measuredDirty = true
            } else if (prev.height != h || prev.index != idx || prev.lines != lines) {
                measuredHeight += h - prev.height
                measuredLines += lines - prev.lines
                prev.index = idx
                prev.height = h
                prev.lines = lines
                measuredDirty = true
            }
        }
        val perLine = if (measuredLines > 0) measuredHeight / measuredLines else lineHeight
        val padding = (info.beforeContentPadding + info.afterContentPadding).toFloat()
        val total = padding + measuredHeight + (blocks.totalLines - measuredLines) * perLine
        val scrolled = list.firstVisibleItemScrollOffset.toFloat() + heightBefore(list.firstVisibleItemIndex, perLine)
        val view = info.viewportSize.height.toFloat()
        return Geometry(view, total, scrolled, info.viewportSize.width.toFloat())
    }

    private fun heightOf(index: Int, perLine: Float): Float = measured[blocks.keys[index]]?.height ?: (blocks.lines(index) * perLine)

    /** Where in the document, from its top, source line [line] stands, as [geometry] last took the heights. */
    private fun documentY(line: Int): Float {
        val blocks = blocks
        val perLine = if (measuredLines > 0) measuredHeight / measuredLines else lineHeight
        val before = list.layoutInfo.beforeContentPadding.toFloat()
        val i = blocks.indexOfLine(line)
        if (i >= blocks.count) return before + heightBefore(blocks.count, perLine)
        val y = before + heightBefore(i, perLine)
        val height = heightOf(i, perLine)
        return y + height * ((line - blocks.first(i)).coerceAtLeast(0).toFloat() / blocks.lines(i))
    }

    private fun tickTop(tick: LaneTick, g: Geometry): Float = ScrollLane.tickTop(documentY(tick.line) / g.total, g.view, density)

    private fun onLane(x: Float, g: Geometry): Boolean = g.total > g.view && x >= g.width - ScrollLane.WIDTH * density

    /** The tick nearest [y] that [y] is on; null where none is. */
    private fun tickAt(y: Float, g: Geometry): LaneTick? =
        ticks.filter { ScrollLane.onTick(y, tickTop(it, g), density) }.minByOrNull { kotlin.math.abs(tickTop(it, g) + density - y) }

    fun draw(canvas: org.jetbrains.skia.Canvas) {
        val g = geometry() ?: return
        if (g.total <= g.view) return
        val palette = palette ?: return
        val (top, height) = ScrollLane.thumb(g.view, g.total, g.scrolled, density)
        ScrollLane.drawThumb(canvas, paint, g.width, top, height, density, palette, lit)
        for (tick in ticks) ScrollLane.drawTick(canvas, paint, g.width, tickTop(tick, g), density, tick.colour)
    }

    /** Scrolls so the thumb's grabbed point is at [y]: to the block there, and as far into it. */
    private fun dragTo(y: Float, g: Geometry) {
        if (blocks.count == 0) return
        val (_, height) = ScrollLane.thumb(g.view, g.total, g.scrolled, density)
        val target = ScrollLane.fractionAt(y, grab, g.view, height) * (g.total - g.view)
        val perLine = if (measuredLines > 0) measuredHeight / measuredLines else lineHeight
        var low = 0
        var high = blocks.count - 1
        while (low < high) {
            val mid = (low + high) ushr 1
            if (heightBefore(mid + 1, perLine) <= target) low = mid + 1 else high = mid
        }
        val at = heightBefore(low, perLine)
        list.requestScrollToItem(low, (target - at).toInt().coerceAtLeast(0))
    }

    /** The lane's clicks and drags, taken before the view's own, which then sees them consumed. */
    suspend fun pointer(scope: PointerInputScope) = scope.awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull() ?: continue
            val g = geometry()
            when (event.type) {
                PointerEventType.Press -> {
                    if (g == null || !event.buttons.isPrimaryPressed || !onLane(change.position.x, g)) continue
                    val y = change.position.y
                    val (top, height) = ScrollLane.thumb(g.view, g.total, g.scrolled, density)
                    val onThumb = y in top..top + height
                    val tick = if (onThumb) null else tickAt(y, g)
                    change.consume()
                    if (tick != null) {
                        onTick(tick.line)
                        continue
                    }
                    grab = if (onThumb) y - top else height / 2
                    dragTo(y, g)
                }
                PointerEventType.Move, PointerEventType.Enter -> {
                    if (grab >= 0f && event.buttons.isPrimaryPressed) {
                        if (g != null) dragTo(change.position.y, g)
                        change.consume()
                        continue
                    }
                    lit = if (g != null && onThumb(change.position.x, change.position.y, g)) ScrollLane.HOVER else ScrollLane.REST
                    icon = when {
                        g == null || !onLane(change.position.x, g) -> null
                        tickAt(change.position.y, g) != null -> PointerIcon.Hand
                        else -> PointerIcon.Default
                    }
                }
                PointerEventType.Release -> {
                    if (grab >= 0f) {
                        grab = -1f
                        if (g != null && onThumb(change.position.x, change.position.y, g)) lit = ScrollLane.HOVER
                        change.consume()
                    }
                }
                PointerEventType.Exit -> if (grab < 0f) {
                    icon = null
                    lit = ScrollLane.REST
                }
            }
        }
    }
}

/** [scrollbar] over this view's right edge: drawn over what it holds, its clicks taken before the view's. */
internal fun Modifier.markdownScrollbar(scrollbar: MarkdownScrollbar): Modifier = this
    .pointerHoverIcon(scrollbar.icon ?: PointerIcon.Default, overrideDescendants = scrollbar.icon != null)
    .pointerInput(scrollbar) { scrollbar.pointer(this) }
    .drawWithContent {
        drawContent()
        drawIntoCanvas { scrollbar.draw(it.nativeCanvas) }
    }
