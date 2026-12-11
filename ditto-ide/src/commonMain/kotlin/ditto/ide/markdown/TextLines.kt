package ditto.ide.markdown

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt

/** The tag Compose marks inline content with in an annotated string, by which its placeholders are found. */
private const val INLINE_CONTENT_TAG = "androidx.compose.foundation.text.inlineContent"

/**
 * Text set line under line as a browser sets it: broken into lines at [maxWidth] as Compose breaks it, then each line
 * drawn so its baseline stands at the pixel Chromium's would, `lineHeight` CSS pixels below the last and [baseline]
 * below its line's top, from where the text stands in the document ([place]'s origin, [inset] below it). Compose's own
 * multi-line text rounds every line to whole pixels, so lines of 19.72 px drift a pixel every few; here they do not. Each
 * line is ordinary text, so it is selected, copied and its links followed as any is. Tells [report] its exact height,
 * [extra] pixels added. A line holding one of [boxes] (inline code in its own font and line height) reaches as high
 * and as low as the box does where that is beyond the line's own, as a browser's line box does; one holding a picture
 * taller than the line is as tall as the picture. A line never ends where [kept] says a browser would not break (after
 * a `/`, inside inline code's padding): it ends at the last space before, or, with none, at the first after, as
 * Chromium lets a word overflow. The first line starts [firstLine] CSS pixels right of the others (CSS `text-indent`,
 * negative to the left).
 *
 * [families] names the text's fonts as the system knows them, to find the pixel row each line's glyphs are drawn on.
 *
 * [decorate] draws behind a line, given the line's layout and its start offset in the whole text. With a [leaf] (live
 * view), line geometry is recorded in [TextHits], and the leaf draws selections behind the text and carets over it.
 */
@Composable
internal fun TextLines(
    text: AnnotatedString,
    style: TextStyle,
    lineHeight: Float,
    baseline: Float,
    families: Map<FontFamily, String>,
    place: Exact,
    report: Exact?,
    modifier: Modifier = Modifier,
    inset: Float = 0f,
    extra: Float = 0f,
    softWrap: Boolean = true,
    boxes: List<InlineBox> = emptyList(),
    kept: ((Int) -> Boolean)? = null,
    firstLine: Float = 0f,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    blank: Set<String> = emptySet(),
    decorate: DrawScope.(layout: TextLayoutResult, start: Int) -> Unit = { _, _ -> },
    leaf: Leaf? = null,
) {
    val measurer = rememberTextMeasurer()
    val placeholders = remember(text, inlineContent) {
        text.getStringAnnotations(INLINE_CONTENT_TAG, 0, text.length).mapNotNull { range ->
            inlineContent[range.item]?.let { AnnotatedString.Range<Placeholder>(it.placeholder, range.start, range.end) }
        }
    }
    val hits = leaf?.hits
    // The live view's text with no links and no inline objects but [blank] ones (room that draws nothing, as inline
    // code's padding): each line laid out here and drawn by this layout, as a line's own text would draw it, with no
    // line composed. The live view selects and places carets itself; a link (clicked, hovered) and an inline object
    // that draws need their line's own text, and the preview's text is selected by its SelectionContainer, so those
    // lines are composed (Line).
    val drawsLines = leaf != null && !text.hasLinkAnnotations(0, text.length) &&
        text.getStringAnnotations(INLINE_CONTENT_TAG, 0, text.length).all { it.item in blank }
    val drawn = remember { mutableStateOf<DrawnLines?>(null) }
    // The text read out as its lines' own texts gave it, whole.
    val drawing = if (!drawsLines) Modifier else Modifier.semantics { this.text = text }.drawBehind {
        val lines = drawn.value ?: return@drawBehind
        for (i in lines.layouts.indices) translate(lines.xs[i].toFloat(), lines.ys[i].toFloat()) {
            lines.decorate(this, lines.layouts[i], lines.starts[i])
            drawText(lines.layouts[i])
        }
    }
    val shown = (if (leaf == null) modifier else modifier
        .onGloballyPositioned { leaf.coordinates = it }
        .drawWithContent {
            leaf.drawSelections(this)
            drawContent()
            leaf.drawLink(this)
            leaf.drawSpelling(this)
            leaf.drawCarets(this)
        }).then(drawing)
    SubcomposeLayout(shown) { constraints ->
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        // Content wider than the line is drawn as wide as the line, its height following.
        val room = if (width == Constraints.Infinity) Float.MAX_VALUE else width.toFloat()
        val inlineContent = inlineContent.mapValues { (_, content) -> fitted(content, room, density, fontScale) }
        val placeholders = placeholders.map { range -> range.copy(item = inlineContent[text.getStringAnnotations(INLINE_CONTENT_TAG, range.start, range.end).first().item]?.placeholder ?: range.item) }
        val wraps = softWrap && width != Constraints.Infinity
        val indent = (firstLine * density).roundToInt()
        val plain = style.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified)
        // The lines of the text from [from] on, laid out [room] pixels wide, as offsets into the whole text.
        fun linesFrom(from: Int, room: Int): List<Pair<Int, Int>> {
            val part = if (from == 0) text else text.subSequence(from, text.length)
            val laid = measurer.measure(
                part, plain, TextOverflow.Clip, softWrap,
                placeholders = if (from == 0) placeholders else placeholders.filter { it.start >= from }.map { it.copy(start = it.start - from, end = it.end - from) },
                constraints = if (wraps) Constraints(maxWidth = room.coerceAtLeast(1)) else Constraints(),
                density = this,
            )
            return (0 until laid.lineCount).map { line -> from + laid.getLineStart(line) to from + laid.getLineEnd(line, visibleEnd = false) }
        }
        // An inline object (padding, a picture) is no space, whatever text stands for it.
        val objects = placeholders.mapTo(HashSet()) { it.start }
        fun space(at: Int) = at !in objects && text[at].isWhitespace() && text[at] != '\n'
        // Where a line may end: after a space (not a line break the text holds), and not where [kept] says no.
        fun breaks(at: Int) = at == text.length || (at > 0 && space(at - 1) && kept?.invoke(at) != true)
        // Each line keeps the spaces it ends with, as a browser's does: typed at the end, they move the caret on; a
        // line break the text holds is not the line's.
        val lines = ArrayList<Pair<Int, Int>>()
        var laid = linesFrom(0, if (wraps) width - indent else width)
        var k = 0
        while (k < laid.size) {
            val (start, end) = laid[k]
            val next = laid.getOrNull(k + 1)?.first
            val held = end > start && text[end - 1] == '\n'
            if (next == null || held || !wraps || kept?.invoke(next) != true) {
                lines += start to if (held) end - 1 else end
                k++
                // The first line laid out at its own width, the rest at the box's.
                if (k == 1 && indent != 0 && next != null && wraps) {
                    laid = linesFrom(next, width)
                    k = 0
                }
                continue
            }
            // A break a browser would not make: back to the last space on the line, else on to the first after.
            val back = (next - 1 downTo start + 1).firstOrNull(::breaks)
            val at = back ?: (next + 1..text.length).first { breaks(it) || text[it - 1] == '\n' }
            val newline = at > 0 && at < text.length && text[at - 1] == '\n'
            lines += start to if (newline) at - 1 else at
            if (at >= text.length) break
            laid = linesFrom(at, width)
            k = 0
        }
        if (lines.isEmpty()) lines += 0 to 0
        val visibleEnds = IntArray(lines.size) { i ->
            var end = lines[i].second
            while (end > lines[i].first && space(end - 1)) end--
            end
        }
        hits?.reset(lines.size)
        val laidOut = arrayOfNulls<TextLayoutResult>(lines.size)
        val widths: IntArray
        val heights: IntArray
        val firsts: IntArray
        var placeables: List<androidx.compose.ui.layout.Placeable> = emptyList()
        if (drawsLines) {
            // Each line as Line lays it out: on its own, unwrapped, with no line height or alignment of its own.
            val lineStyle = style.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, textAlign = TextAlign.Unspecified)
            for ((index, line) in lines.withIndex()) {
                // The line's own inline objects, as its text's would take them.
                val held = placeholders.filter { it.start >= line.first && it.end <= line.second }.map { it.copy(start = it.start - line.first, end = it.end - line.first) }
                val layout = measurer.measure(text.subSequence(line.first, line.second), lineStyle, TextOverflow.Clip, softWrap = false, placeholders = held, constraints = Constraints(), density = this)
                laidOut[index] = layout
                hits?.layouts?.set(index, layout)
            }
            widths = IntArray(lines.size) { laidOut[it]!!.size.width }
            heights = IntArray(lines.size) { laidOut[it]!!.size.height }

        } else {
            placeables = subcompose(Unit) {
                for ((index, line) in lines.withIndex()) Line(text, line.first, line.second, style, inlineContent, decorate) {
                    laidOut[index] = it
                    hits?.layouts?.set(index, it)
                }
            }.map { it.measure(Constraints()) }
            widths = IntArray(placeables.size) { placeables[it].width }
            heights = IntArray(placeables.size) { placeables[it].height }
        }
        // Where each line's glyphs stand in it, as Skia draws them.
        val scale = density * fontScale
        firsts = IntArray(lines.size) { i -> CssText.glyphBaseline(text, lines[i].first, lines[i].second, style, families, placeholders, scale) }
        // A line whose picture reaches over its glyphs has its baseline below the picture.
        for (i in lines.indices) {
            val layout = laidOut[i] ?: continue
            val held = placeholders.any { it.start >= lines[i].first && it.start < lines[i].second && it.item.placeholderVerticalAlign == PlaceholderVerticalAlign.AboveBaseline }
            if (held) firsts[i] = kotlin.math.max(firsts[i], layout.firstBaseline.roundToInt())
        }
        // How wide each line's text is without those spaces, which hang past it as a browser's do: what it is aligned by.
        fun shownWidth(i: Int): Int {
            val layout = laidOut[i] ?: return widths[i]
            val visible = visibleEnds[i] - lines[i].first
            if (visible >= layout.layoutInput.text.length) return widths[i]
            return layout.getHorizontalPosition(visible, usePrimaryDirection = true).roundToInt().coerceAtMost(widths[i])
        }
        val origin = (place.origin + inset * density)
        // Each line's top, its baseline below that and its height, in pixels at fractions of one; the lines below a
        // taller line follow it.
        val count = lines.size
        // How far each line's pictures reach over its baseline, on which they stand (CSS pixels).
        val pictures = FloatArray(count)
        for (range in placeholders) {
            if (text.getStringAnnotations(INLINE_CONTENT_TAG, range.start, range.end).firstOrNull()?.item in blank) continue
            val placeholder = range.item
            if (placeholder.placeholderVerticalAlign != PlaceholderVerticalAlign.AboveBaseline || !placeholder.height.isSp) continue
            val line = lines.indexOfFirst { range.start >= it.first && range.start < it.second }
            if (line >= 0) pictures[line] = kotlin.math.max(pictures[line], placeholder.height.value * fontScale)
        }
        val tops = FloatArray(count + 1)
        val aboves = FloatArray(count)
        val pictured = BooleanArray(count)
        for (i in 0 until count) {
            var above = kotlin.math.max(baseline, pictures[i])
            var below = lineHeight - baseline
            for (box in boxes) if (box.start < lines[i].second && box.end > lines[i].first) {
                above = kotlin.math.max(above, box.above)
                below = kotlin.math.max(below, box.below)
            }
            var tall = (above + below) * density
            if (heights[i] > tall) {
                tall = heights[i].toFloat()
                pictured[i] = true
            }
            aboves[i] = above * density
            tops[i + 1] = tops[i] + tall
        }
        val ys = IntArray(count) { i ->
            if (pictured[i]) (origin + tops[i]).roundToInt() - origin.roundToInt()
            else (origin + tops[i] + aboves[i]).roundToInt() - firsts[i] - origin.roundToInt()
        }
        report?.height = tops[count] / density + extra
        val layoutWidth = if (width == Constraints.Infinity) (0 until count).maxOfOrNull(::shownWidth) ?: 0 else width
        val height = (origin + tops[count]).roundToInt() - origin.roundToInt()
        val xs = IntArray(count) { i ->
            (if (i == 0) indent else 0) + when (style.textAlign) {
                TextAlign.Center -> (layoutWidth - shownWidth(i)) / 2
                TextAlign.End, TextAlign.Right -> layoutWidth - shownWidth(i)
                else -> 0
            }
        }
        if (hits != null) {
            for ((i, line) in lines.withIndex()) {
                hits.starts[i] = line.first
                hits.ends[i] = line.second
                hits.xs[i] = xs[i]
                // Line box: from this line's top to the next line's top, as browsers size carets and selections.
                hits.tops[i] = ((origin + tops[i]).roundToInt() - origin.roundToInt()).toFloat()
                hits.bottoms[i] = ((origin + tops[i + 1]).roundToInt() - origin.roundToInt()).toFloat()
                hits.baselines[i] = (ys[i] + firsts[i]).toFloat()
            }
            hits.length = text.length
        }
        if (drawsLines) drawn.value = DrawnLines(laidOut.requireNoNulls(), IntArray(count) { lines[it].first }, xs, ys, decorate)
        layout(layoutWidth, height) {
            for ((i, placeable) in placeables.withIndex()) placeable.place(xs[i], ys[i])
        }
    }
}

/**
 * An inline box in a text from [start] to [end], reaching [above] CSS pixels over its baseline and [below] under it,
 * half its own line's extra height each way as Chromium shares it.
 */
internal class InlineBox(val start: Int, val end: Int, val above: Float, val below: Float)

/** [content] no wider than [room] pixels, as tall as that scale leaves it. */
private fun fitted(content: InlineTextContent, room: Float, density: Float, fontScale: Float): InlineTextContent {
    val placeholder = content.placeholder
    if (placeholder.width.isSp.not() || placeholder.height.isSp.not()) return content
    val wide = placeholder.width.value * density * fontScale
    if (wide <= room) return content
    val scale = room / wide
    return InlineTextContent(Placeholder(androidx.compose.ui.unit.TextUnit(room / (density * fontScale), androidx.compose.ui.unit.TextUnitType.Sp), androidx.compose.ui.unit.TextUnit(placeholder.height.value * scale, androidx.compose.ui.unit.TextUnitType.Sp), placeholder.placeholderVerticalAlign), content.children)
}

/** The lines a [TextLines] draws itself: each line's layout, its start in the whole text and where it stands. */
private class DrawnLines(
    val layouts: Array<TextLayoutResult>,
    val starts: IntArray,
    val xs: IntArray,
    val ys: IntArray,
    val decorate: DrawScope.(TextLayoutResult, Int) -> Unit,
)

/** One line of [text], from [start] to [end], drawn on its own with what [decorate] draws behind it. */
@Composable
private fun Line(
    text: AnnotatedString,
    start: Int,
    end: Int,
    style: TextStyle,
    inlineContent: Map<String, InlineTextContent>,
    decorate: DrawScope.(TextLayoutResult, Int) -> Unit,
    laidOut: (TextLayoutResult) -> Unit,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    BasicText(
        text.subSequence(start, end),
        style = style.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, textAlign = TextAlign.Unspecified),
        softWrap = false,
        inlineContent = inlineContent,
        onTextLayout = {
            layout = it
            laidOut(it)
        },
        modifier = Modifier.drawBehind { layout?.let { decorate(it, start) } },
    )
}

/**
 * Line geometry of a [TextLines] from its last layout, in its own pixels: each line's text range, x offset and box.
 * Used for hit testing and caret and selection placement.
 */
internal class TextHits {
    var starts = IntArray(0)
    var ends = IntArray(0)
    var xs = IntArray(0)
    var tops = FloatArray(0)
    var bottoms = FloatArray(0)
    var baselines = FloatArray(0)
    var layouts = arrayOfNulls<TextLayoutResult>(0)

    /** Whole text length. */
    var length = 0

    val lineCount: Int get() = starts.size

    fun reset(lines: Int) {
        if (starts.size == lines) return
        starts = IntArray(lines)
        ends = IntArray(lines)
        xs = IntArray(lines)
        tops = FloatArray(lines)
        bottoms = FloatArray(lines)
        baselines = FloatArray(lines)
        layouts = arrayOfNulls(lines)
    }

    /** Line containing [offset]: the last line starting at or before it (a wrap point belongs to the next line). */
    fun lineOf(offset: Int): Int {
        var line = 0
        while (line + 1 < starts.size && starts[line + 1] <= offset) line++
        return line
    }

    /** Line whose box contains [y], or the nearest. */
    fun lineAt(y: Float): Int {
        for (line in starts.indices) if (y < bottoms[line]) return line
        return starts.size - 1
    }

    /** X of display offset [offset] on [line]. */
    fun x(offset: Int, line: Int = lineOf(offset)): Float {
        if (starts.isEmpty()) return 0f
        val layout = layouts[line] ?: return xs[line].toFloat()
        val local = (offset - starts[line]).coerceIn(0, layout.layoutInput.text.length)
        return xs[line] + layout.getHorizontalPosition(local, usePrimaryDirection = true)
    }

    /** Caret rectangle at [offset], [width] wide, spanning its line box. */
    fun caret(offset: Int, width: Float): Rect {
        if (starts.isEmpty()) return Rect(0f, 0f, width, 0f)
        val line = lineOf(offset)
        val x = x(offset, line)
        return Rect(x, tops[line], x + width, bottoms[line])
    }

    /** Display offset nearest [x] on [line]. */
    fun offsetAt(line: Int, x: Float): Int {
        val layout = layouts[line] ?: return starts[line]
        return starts[line] + layout.getOffsetForPosition(Offset(x - xs[line], layout.size.height / 2f))
    }

    /** Display offset nearest [point]. */
    fun offsetAt(point: Offset): Int = if (starts.isEmpty()) 0 else offsetAt(lineAt(point.y), point.x)

    /** Each line's part of display range [from]..[to] at its text's baseline: left, right and baseline, for an underline. */
    fun underlines(from: Int, to: Int): List<Rect> {
        val out = ArrayList<Rect>()
        for (line in starts.indices) {
            val next = if (line + 1 < starts.size) starts[line + 1] else length
            val a = maxOf(from, starts[line])
            val b = minOf(to, next, ends[line])
            if (b <= a) continue
            out += Rect(x(a, line), baselines[line], x(b, line), baselines[line])
        }
        return out
    }

    /** Selection rectangles for display range [from]..[to], one per line. */
    fun boxes(from: Int, to: Int): List<Rect> {
        val out = ArrayList<Rect>()
        for (line in starts.indices) {
            val next = if (line + 1 < starts.size) starts[line + 1] else length
            val a = maxOf(from, starts[line])
            val b = minOf(to, next)
            if (b <= a) continue
            val left = x(a, line)
            // Selection past a line's end extends 4 px, as browsers show the line break.
            val right = if (to > ends[line] && line + 1 < starts.size) maxOf(x(ends[line], line) + 4f, left) else x(minOf(b, ends[line]), line)
            out += Rect(left, tops[line], right, bottoms[line])
        }
        return out
    }
}
