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

    val count: Int get() = keys.size

    fun lines(index: Int): Int = spans[index]

    fun first(index: Int): Int = first[index]

    fun last(index: Int): Int = first[index] + spans[index] - 1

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
            // What was laid out of the blocks kept stays known.
            val kept = HashMap<Any, Float>()
            measuredHeight = 0f
            measuredLines = 0
            for (i in 0 until value.count) heights[value.keys[i]]?.let {
                kept[value.keys[i]] = it
                measuredHeight += it
                measuredLines += value.lines(i)
            }
            heights = kept
            field = value
        }
    var ticks: List<LaneTick> = emptyList()
    var palette: ditto.ide.code.EditorPalette? = null
    /** Told of a click on a tick, with its line. */
    var onTick: (Int) -> Unit = {}
    /** A line's height when no block has been laid out yet, in pixels. */
    var lineHeight = 20f
    var density = 1f

    private var heights = HashMap<Any, Float>()
    private var measuredHeight = 0f
    private var measuredLines = 0
    private var measuredWidth = -1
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

    /** Takes the heights of the blocks laid out now, then the view's height, the document's and how far it is scrolled. */
    private fun geometry(): Geometry? {
        val info = list.layoutInfo
        val blocks = blocks
        if (blocks.count == 0 || info.totalItemsCount != blocks.count) return null
        // At another width every block stands at another height.
        if (info.viewportSize.width != measuredWidth) {
            heights.clear()
            measuredHeight = 0f
            measuredLines = 0
            measuredWidth = info.viewportSize.width
        }
        for (item in info.visibleItemsInfo) {
            val key = blocks.keys.getOrNull(item.index) ?: continue
            val old = heights.put(key, item.size.toFloat())
            if (old == null) measuredLines += blocks.lines(item.index) else measuredHeight -= old
            measuredHeight += item.size
        }
        val perLine = if (measuredLines > 0) measuredHeight / measuredLines else lineHeight
        var total = (info.beforeContentPadding + info.afterContentPadding).toFloat()
        var scrolled = list.firstVisibleItemScrollOffset.toFloat()
        val first = list.firstVisibleItemIndex
        for (i in 0 until blocks.count) {
            val height = heightOf(i, perLine)
            total += height
            if (i < first) scrolled += height
        }
        val view = info.viewportSize.height.toFloat()
        return Geometry(view, total, scrolled, info.viewportSize.width.toFloat())
    }

    private fun heightOf(index: Int, perLine: Float): Float = heights[blocks.keys[index]] ?: (blocks.lines(index) * perLine)

    /** Where in the document, from its top, source line [line] stands, as [geometry] last took the heights. */
    private fun documentY(line: Int): Float {
        val blocks = blocks
        val perLine = if (measuredLines > 0) measuredHeight / measuredLines else lineHeight
        var y = list.layoutInfo.beforeContentPadding.toFloat()
        for (i in 0 until blocks.count) {
            val height = heightOf(i, perLine)
            if (line <= blocks.last(i)) return y + height * ((line - blocks.first(i)).coerceAtLeast(0).toFloat() / blocks.lines(i))
            y += height
        }
        return y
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
        ScrollLane.drawThumb(canvas, paint, g.width, top, height, density, ScrollLane.thumbColour(palette, lit))
        for (tick in ticks) ScrollLane.drawTick(canvas, paint, g.width, tickTop(tick, g), density, tick.colour)
    }

    /** Scrolls so the thumb's grabbed point is at [y]: to the block there, and as far into it. */
    private fun dragTo(y: Float, g: Geometry) {
        val (_, height) = ScrollLane.thumb(g.view, g.total, g.scrolled, density)
        val target = ScrollLane.fractionAt(y, grab, g.view, height) * (g.total - g.view)
        val perLine = if (measuredLines > 0) measuredHeight / measuredLines else lineHeight
        var at = 0f
        for (i in 0 until blocks.count) {
            val block = heightOf(i, perLine)
            if (at + block > target || i == blocks.count - 1) {
                list.requestScrollToItem(i, (target - at).toInt().coerceAtLeast(0))
                return
            }
            at += block
        }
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
