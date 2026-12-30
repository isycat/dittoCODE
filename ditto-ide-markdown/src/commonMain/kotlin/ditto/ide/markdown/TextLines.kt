package ditto.ide.markdown

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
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
internal const val INLINE_CONTENT_TAG = "androidx.compose.foundation.text.inlineContent"

/** Shared [TextMeasurer] for all paragraphs of a Markdown view, avoiding a separate measurer and cache per block. */
internal val LocalMarkdownTextMeasurer = staticCompositionLocalOf<TextMeasurer?> { null }

/** Shared no-op line decoration lambda. */
internal val NO_DECORATE: DrawScope.(layout: TextLayoutResult, start: Int, baseline: Float) -> Unit = { _, _, _ -> }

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
 * With [overhangs] a line stays [lineHeight] tall where its font is taller, which reaches past it both ways, as CSS's
 * `line-height: 1` has it.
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
    decorate: DrawScope.(layout: TextLayoutResult, start: Int, baseline: Float) -> Unit = NO_DECORATE,
    leaf: Leaf? = null,
    overhangs: Boolean = false,
    unwrappedLayout: (() -> TextLayoutResult?)? = null,
) {
    val measurer = LocalMarkdownTextMeasurer.current ?: rememberTextMeasurer()
    // The text's inline objects, and the name of each in [inlineContent].
    val (placeholders, names, allBlankInline) = remember(text, inlineContent, blank) {
        if (inlineContent.isEmpty()) Triple(emptyList<AnnotatedString.Range<Placeholder>>(), emptyList<String>(), true)
        else {
            val all = text.getStringAnnotations(INLINE_CONTENT_TAG, 0, text.length)
            val objects = if (all.all { it.item in inlineContent }) all else all.filter { it.item in inlineContent }
            Triple(
                objects.map { AnnotatedString.Range<Placeholder>(inlineContent.getValue(it.item).placeholder, it.start, it.end) },
                objects.map { it.item },
                all.all { it.item in blank },
            )
        }
    }
    val laidLines = remember(measurer) { LaidLines() }
    val hits = leaf?.hits
    // The live view's text with no links and no inline objects but [blank] ones (room that draws nothing, as inline
    // code's padding): each line laid out here and drawn by this layout, as a line's own text would draw it, with no
    // line composed. The live view selects and places carets itself; a link (clicked, hovered) and an inline object
    // that draws need their line's own text, and the preview's text is selected by its SelectionContainer, so those
    // lines are composed (Line).
    val drawsLines = leaf != null && !text.hasLinkAnnotations(0, text.length) && allBlankInline
    val composed = if (drawsLines) null else remember { ArrayList<ComposedLine>() }
    val drawn = if (drawsLines) remember { mutableStateOf<DrawnLines?>(null) } else null
    // The text read out as its lines' own texts gave it, whole.
    val drawing = if (!drawsLines) Modifier else Modifier.semantics { this.text = text }.drawBehind {
        val lines = drawn!!.value ?: return@drawBehind
        val hasDecorate = lines.decorate !== NO_DECORATE
        val root = leaf.block.state.root
        val coords = leaf.coordinates
        val cullTop: Float
        val cullBottom: Float
        if (lines.layouts.size > 4 && root != null && root.isAttached && coords != null && coords.isAttached) {
            val localTop = coords.localPositionOf(root, Offset.Zero).y
            val localBottom = coords.localPositionOf(root, Offset(0f, root.size.height.toFloat())).y
            cullTop = localTop - lines.maxLineHeight
            cullBottom = localBottom + lines.maxLineHeight
        } else {
            cullTop = Float.NEGATIVE_INFINITY
            cullBottom = Float.POSITIVE_INFINITY
        }
        for (i in lines.layouts.indices) {
            val y = lines.ys[i]
            if (y < cullTop || y > cullBottom) continue
            val layout = lines.layoutOf(i)
            translate(lines.xs[i].toFloat(), y.toFloat()) {
                if (hasDecorate) lines.decorate(this, layout, lines.starts[i], lines.baselines[i].toFloat())
                drawText(layout)
            }
        }
    }
    val shown = (if (leaf == null) modifier else modifier
        .onPlaced { leaf.coordinates = it }
        .onGloballyPositioned { leaf.coordinates = it }
        .let { if (leaf.node is ditto.commonmark.ext.gfm.tables.TableCell) it.bringIntoViewRequester(leaf.bringer) else it }
        .drawWithContent {
            leaf.drawSelections(this)
            drawContent()
            leaf.drawSpelling(this)
            leaf.drawProblems(this)
            leaf.drawCarets(this)
        }).then(drawing)

    fun MeasureScope.measureAll(
        constraints: Constraints,
        composeLines: ((List<Pair<Int, Int>>, Map<String, InlineTextContent>, IntArray) -> List<androidx.compose.ui.layout.Placeable>)?,
    ): MeasureResult {
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        // Content wider than the line is drawn as wide as the line, its height following.
        val room = if (width == Constraints.Infinity) Float.MAX_VALUE else width.toFloat()
        val fittedInline = if (inlineContent.isEmpty()) emptyMap() else inlineContent.mapValues { (_, content) -> fitted(content, room, density, fontScale) }
        val fittedPlaceholders = if (placeholders.isEmpty()) emptyList() else placeholders.mapIndexed { i, range -> range.copy(item = fittedInline.getValue(names[i]).placeholder) }
        val wraps = softWrap && width != Constraints.Infinity
        val indent = (firstLine * density).roundToInt()
        val lineStyle = style.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, textAlign = TextAlign.Unspecified)
        // An inline object (padding, a picture) is no space, whatever text stands for it.
        val objects = if (fittedPlaceholders.isEmpty()) emptySet() else fittedPlaceholders.mapTo(HashSet()) { it.start }
        fun space(at: Int) = at !in objects && text[at].isWhitespace() && text[at] != '\n'
        // Where a line may end: after a space (not a line break the text holds), and not where [kept] says no.
        fun breaks(at: Int) = at == text.length || (at > 0 && space(at - 1) && kept?.invoke(at) != true)
        // Reuse an already-measured unwrapped single-line layout (e.g. from TableGrid's cell width pass) when it fits.
        val premeasured = unwrappedLayout?.invoke()?.takeIf { layout ->
            indent == 0 && !text.text.contains('\n') &&
                layout.size.width <= width &&
                layout.layoutInput.text == text &&
                layout.layoutInput.style == lineStyle &&
                layout.layoutInput.density.density == density &&
                layout.layoutInput.density.fontScale == fontScale &&
                layout.layoutInput.placeholders == fittedPlaceholders
        }
        // Each line keeps the spaces it ends with, as a browser's does: typed at the end, they move the caret on; a
        // line break the text holds is not the line's.
        laidLines.begin(LaidLines.Setting(lineStyle, families, density, fontScale, width, indent, wraps, softWrap), text, fittedPlaceholders)
        val lines = if (premeasured != null) listOf(0 to text.length) else laidLines.lines(kept, ::breaks) { part, held, wrap ->
            measurer.measure(
                part, lineStyle, TextOverflow.Clip, softWrap, placeholders = held,
                constraints = if (wrap != null) Constraints(maxWidth = wrap.coerceAtLeast(1)) else Constraints(), density = this,
            )
        }
        val known = Array(lines.size) { laidLines.drawn(lines[it].first, lines[it].second) }
        val visibleEnds = IntArray(lines.size) { i ->
            var end = lines[i].second
            while (end > lines[i].first && space(end - 1)) end--
            end
        }
        hits?.reset(lines.size)
        // Where each line's glyphs stand in it, as Skia draws them.
        val scale = density * fontScale
        // Defer per-line shaping only for very tall blocks (> 64 lines, taller than two viewports) so normal blocks
        // stay eagerly pre-shaped during LazyColumn idle prefetch.
        val canDefer = drawsLines && lines.size > 64 && width != Constraints.Infinity &&
            style.textAlign != TextAlign.Center && style.textAlign != TextAlign.End && style.textAlign != TextAlign.Right
        val maxHeights = if (canDefer && !overhangs) IntArray(lines.size) else null
        val glyphBaselines = CssText.glyphBaselines(text, lines, known, style, families, fittedPlaceholders, scale, maxHeights)
        val laidOut = arrayOfNulls<TextLayoutResult>(lines.size)
        val fastSlice = lines.size > 1 && text.paragraphStyles.isEmpty()
        val spanStyles = if (fastSlice) text.spanStyles else emptyList()
        val measureDensity = androidx.compose.ui.unit.Density(density, fontScale)
        fun measureLine(index: Int): TextLayoutResult {
            laidOut[index]?.let { return it }
            val lineStart = lines[index].first
            val lineEnd = lines[index].second
            val held = placeholdersForLine(fittedPlaceholders, lineStart, lineEnd)
            val part = if (lineStart == 0 && lineEnd == text.length) text
            else if (fastSlice) sliceLine(text.text, spanStyles, lineStart, lineEnd)
            else text.subSequence(lineStart, lineEnd)
            val layout = measurer.measure(part, lineStyle, TextOverflow.Clip, softWrap = false, placeholders = held, constraints = Constraints(), density = measureDensity)
            laidOut[index] = layout
            hits?.layouts?.set(index, layout)
            laidLines.keep(lineStart, lineEnd, layout, glyphBaselines[index])
            return layout
        }
        val widths: IntArray
        val heights: IntArray
        var placeables: List<androidx.compose.ui.layout.Placeable> = emptyList()
        if (drawsLines) {
            // Reuse the single-line layout that LaidLines (or TableGrid) already measured when the whole text fit on one line.
            val reusedSingle = premeasured ?: if (lines.size == 1 && lines[0].first == 0 && lines[0].second == text.length) laidLines.singleLine() else null
            for (index in lines.indices) {
                val cached = known[index]?.layout ?: if (index == 0) reusedSingle else null
                if (cached != null) {
                    laidOut[index] = cached
                    hits?.layouts?.set(index, cached)
                } else if (!canDefer) {
                    measureLine(index)
                }
            }
            widths = if (canDefer) IntArray(0) else IntArray(lines.size) { laidOut[it]!!.size.width }
            heights = if (canDefer) IntArray(0) else IntArray(lines.size) { laidOut[it]!!.size.height }
        } else {
            placeables = composeLines!!(lines, fittedInline, glyphBaselines)
            val list = composed!!
            for (index in lines.indices) {
                laidOut[index] = list[index].layout
                hits?.layouts?.set(index, list[index].layout)
            }
            widths = IntArray(placeables.size) { placeables[it].width }
            heights = IntArray(placeables.size) { placeables[it].height }
        }
        val firsts = IntArray(lines.size) { i ->
            val (start, end) = lines[i]
            val first = glyphBaselines[i]
            laidLines.keep(start, end, if (drawsLines) laidOut[i] else null, first)
            first
        }
        // A line whose picture reaches over its glyphs has its baseline below the picture.
        if (fittedPlaceholders.isNotEmpty() && !allBlankInline) {
            var p = 0
            for (i in lines.indices) {
                val layout = laidOut[i] ?: continue
                while (p < fittedPlaceholders.size && fittedPlaceholders[p].start < lines[i].first) p++
                var q = p
                var held = false
                while (q < fittedPlaceholders.size && fittedPlaceholders[q].start < lines[i].second) {
                    if (fittedPlaceholders[q].item.placeholderVerticalAlign == PlaceholderVerticalAlign.AboveBaseline) {
                        held = true
                        break
                    }
                    q++
                }
                if (held) firsts[i] = kotlin.math.max(firsts[i], layout.firstBaseline.roundToInt())
            }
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
        if (!allBlankInline) {
            for ((i, range) in fittedPlaceholders.withIndex()) {
                if (names[i] in blank) continue
                val placeholder = range.item
                if (placeholder.placeholderVerticalAlign != PlaceholderVerticalAlign.AboveBaseline || !placeholder.height.isSp) continue
                val line = lines.indexOfFirst { range.start >= it.first && range.start < it.second }
                if (line >= 0) pictures[line] = kotlin.math.max(pictures[line], placeholder.height.value * fontScale)
            }
        }
        val tops = FloatArray(count + 1)
        val aboves = FloatArray(count)
        val pictured = BooleanArray(count)
        var maxLineTall = lineHeight * density
        for (i in 0 until count) {
            var above = kotlin.math.max(baseline, pictures[i])
            var below = lineHeight - baseline
            for (box in boxes) if (box.start < lines[i].second && box.end > lines[i].first) {
                above = kotlin.math.max(above, box.above)
                below = kotlin.math.max(below, box.below)
            }
            var tall = (above + below) * density
            if (!overhangs) {
                val h = if (!canDefer) heights[i] else {
                    val bound = maxHeights?.get(i) ?: 0
                    if (bound > tall) (laidOut[i] ?: measureLine(i)).size.height else 0
                }
                if (h > tall) {
                    tall = h.toFloat()
                    pictured[i] = true
                }
            }
            if (tall > maxLineTall) maxLineTall = tall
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
        if (drawsLines) {
            val drawnLines = DrawnLines(laidOut, IntArray(count) { lines[it].first }, xs, ys, glyphBaselines, decorate, maxLineTall, ::measureLine)
            drawn!!.value = drawnLines
            hits?.layoutProvider = drawnLines::layoutOf
        } else {
            hits?.layoutProvider = null
        }
        return layout(layoutWidth, height) {
            for ((i, placeable) in placeables.withIndex()) placeable.place(xs[i], ys[i])
        }
    }

    if (drawsLines) {
        Layout(modifier = shown) { _, constraints -> measureAll(constraints, null) }
    } else {
        SubcomposeLayout(shown) { constraints ->
            measureAll(constraints) { lines, fittedInline, glyphBaselines ->
                val list = composed!!
                while (list.size < lines.size) list += ComposedLine()
                for ((index, line) in lines.withIndex()) list[index].drawnWith(line.first, glyphBaselines[index].toFloat(), decorate)
                subcompose(Unit) {
                    for ((index, line) in lines.withIndex()) Line(text.subSequence(line.first, line.second), style, fittedInline, list[index])
                }.map { it.measure(Constraints()) }
            }
        }
    }
}

/** The placeholders inside `[lineStart, lineEnd)` shifted to line-local offsets, using binary search on sorted [placeholders]. */
private fun placeholdersForLine(
    placeholders: List<AnnotatedString.Range<Placeholder>>,
    lineStart: Int,
    lineEnd: Int,
): List<AnnotatedString.Range<Placeholder>> {
    if (placeholders.isEmpty()) return emptyList()
    var low = 0
    var high = placeholders.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (placeholders[mid].end <= lineStart) low = mid + 1 else high = mid
    }
    var end = low
    while (end < placeholders.size && placeholders[end].start < lineEnd) end++
    if (end == low) return emptyList()
    return List(end - low) { k ->
        val r = placeholders[low + k]
        r.copy(start = r.start - lineStart, end = r.end - lineStart)
    }
}

/** Slices [raw] and [spans] to `[start, end)` without copying string annotations that [TextMeasurer] does not read. */
private fun sliceLine(raw: String, spans: List<AnnotatedString.Range<androidx.compose.ui.text.SpanStyle>>, start: Int, end: Int): AnnotatedString {
    val text = raw.substring(start, end)
    if (spans.isEmpty()) return AnnotatedString(text)
    var lineSpans: ArrayList<AnnotatedString.Range<androidx.compose.ui.text.SpanStyle>>? = null
    for (span in spans) {
        if (span.end <= start || span.start >= end) continue
        val a = (span.start - start).coerceAtLeast(0)
        val b = (span.end - start).coerceAtMost(end - start)
        if (b <= a) continue
        if (lineSpans == null) lineSpans = ArrayList(4)
        lineSpans += AnnotatedString.Range(span.item, a, b)
    }
    return if (lineSpans == null) AnnotatedString(text) else AnnotatedString(text, lineSpans)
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

/** The lines a [TextLines] draws itself: each line's layout (measured lazily when visible), its start in the whole text and where it stands. */
private class DrawnLines(
    val layouts: Array<TextLayoutResult?>,
    val starts: IntArray,
    val xs: IntArray,
    val ys: IntArray,
    val baselines: IntArray,
    val decorate: DrawScope.(TextLayoutResult, Int, Float) -> Unit,
    val maxLineHeight: Float,
    private val measureLine: (Int) -> TextLayoutResult,
) {
    fun layoutOf(index: Int): TextLayoutResult = layouts[index] ?: measureLine(index)
}

/**
 * What a composed [Line] keeps from one layout of its text to the next. What it gives the line's own text stays the same
 * object, so a line with the text it had is not laid out again.
 */
private class ComposedLine {
    /** The line's last layout, read where the lines are placed, which a change of it is part of. */
    var layout: TextLayoutResult? = null
        private set
    private var drawn by mutableStateOf<TextLayoutResult?>(null)
    private var start by mutableStateOf(0)
    private var baseline by mutableStateOf(0f)
    private var decorate by mutableStateOf<DrawScope.(TextLayoutResult, Int, Float) -> Unit>(NO_DECORATE)

    /** The line starts at [start] in the whole text, [decorate] draws behind it. */
    fun drawnWith(start: Int, baseline: Float, decorate: DrawScope.(TextLayoutResult, Int, Float) -> Unit) {
        this.start = start
        this.baseline = baseline
        this.decorate = decorate
    }

    val laidOut: (TextLayoutResult) -> Unit = {
        layout = it
        drawn = it
    }

    val modifier: Modifier = Modifier.drawBehind {
        if (decorate !== NO_DECORATE) drawn?.let { decorate(it, start, baseline) }
    }
}

/** One line's [text], drawn on its own with what [line] draws behind it. */
@Composable
private fun Line(text: AnnotatedString, style: TextStyle, inlineContent: Map<String, InlineTextContent>, line: ComposedLine) {
    BasicText(
        text,
        style = style.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, textAlign = TextAlign.Unspecified),
        softWrap = false,
        inlineContent = inlineContent,
        onTextLayout = line.laidOut,
        modifier = line.modifier,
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
    var layoutProvider: ((Int) -> TextLayoutResult?)? = null

    /** Whole text length. */
    var length = 0

    val lineCount: Int get() = starts.size

    fun reset(lines: Int) {
        layoutProvider = null
        if (starts.size == lines) {
            layouts.fill(null)
            return
        }
        starts = IntArray(lines)
        ends = IntArray(lines)
        xs = IntArray(lines)
        tops = FloatArray(lines)
        bottoms = FloatArray(lines)
        baselines = FloatArray(lines)
        layouts = arrayOfNulls(lines)
    }

    private fun layoutOf(line: Int): TextLayoutResult? = layouts[line] ?: layoutProvider?.invoke(line)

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
        val layout = layoutOf(line) ?: return xs[line].toFloat()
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
        val layout = layoutOf(line) ?: return starts[line]
        return starts[line] + layout.getOffsetForPosition(Offset(x - xs[line], layout.size.height / 2f))
    }

    /** Display offset nearest [point]. */
    fun offsetAt(point: Offset): Int = if (starts.isEmpty()) 0 else offsetAt(lineAt(point.y), point.x)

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
