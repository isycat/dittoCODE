package ditto.ide.mermaid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.Side
import ditto.ide.Disk
import ditto.ide.DocumentBar
import ditto.ide.FootBar
import ditto.ide.code.CodeTheme
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import toolkit.text.loc
import toolkit.ui.wheelNotches

/** How far a diagram is zoomed in and moved from where it stands of itself, about the view's middle, as GitHub's viewer has it. */
@Stable
internal class DiagramPlace {
    var zoom by mutableFloatStateOf(1f)
        private set
    var moved by mutableStateOf(Offset.Zero)
        private set
    var size by mutableStateOf(IntSize.Zero)

    val untouched: Boolean get() = zoom == 1f && moved == Offset.Zero

    /** Zoomed to [to], the point [about] of the view staying where it is (GitHub's buttons zoom about the middle of what is shown unmoved). */
    fun zoomTo(to: Float, about: Offset? = null) {
        val next = to.coerceIn(LEAST_ZOOM, MOST_ZOOM)
        if (about != null) {
            val middle = Offset(size.width / 2f, size.height / 2f)
            moved = about - middle - (about - middle - moved) * (next / zoom)
        }
        zoom = next
    }

    fun move(by: Offset) {
        moved += by
    }

    fun reset() {
        zoom = 1f
        moved = Offset.Zero
    }

    companion object {
        const val LEAST_ZOOM = 0.5f
        const val MOST_ZOOM = 8f
    }
}

/** A diagram's picture on a view of a size: unzoomed, at [scale] from [origin]. */
private class Standing(val origin: Offset, val scale: Float)

private fun DiagramPlace.toPicture(point: Offset, standing: Standing): Offset {
    val middle = Offset(size.width / 2f, size.height / 2f)
    return ((point - middle - moved) / zoom + middle - standing.origin) / standing.scale
}

/** Draws [picture] as [standing] and [place] have it. */
private fun DrawScope.draw(picture: SvgPicture, standing: Standing, place: DiagramPlace) {
    val middle = Offset(size.width / 2, size.height / 2)
    val corner = middle + place.moved + (standing.origin - middle) * place.zoom
    val scale = standing.scale * place.zoom
    drawIntoCanvas {
        val canvas = it.nativeCanvas
        canvas.save()
        canvas.translate(corner.x, corner.y)
        canvas.scale(scale, scale)
        canvas.drawPicture(picture.picture)
        canvas.restore()
    }
}

/**
 * The diagram of [code] among other text, as GitHub's page shows one: in the middle, scaled down to the width where it is
 * wider, at least [LEAST_HEIGHT] tall, with a bar to zoom it while the pointer is over it. Zoomed,
 * a drag moves it. A link in it is followed by a click, or where the text is edited ([onEdit]) by Ctrl+click, as that
 * text's own are. Where the text is no diagram, what is wrong over
 * [source], as GitHub shows it.
 */
@Composable
internal fun DiagramBlock(
    code: String, theme: CodeTheme, onEdit: (() -> Unit)?, onLink: (String) -> Unit, modifier: Modifier,
    corner: @Composable (Modifier) -> Unit, source: @Composable () -> Unit,
) {
    val look = remember(theme) { DiagramLook.of(theme) }
    var diagram by remember { mutableStateOf<Diagram?>(null) }
    // What is drawn already shows at once; until a new one is, the last stays.
    val shown = remember(code, look) { Diagrams.ready(code, look) } ?: diagram
    LaunchedEffect(code, look) { diagram = Diagrams.of(code, look) }
    when (shown) {
        null -> Box(modifier.fillMaxWidth().layout { _, constraints -> layout(constraints.maxWidth, LEAST_HEIGHT.dp.roundToPx()) {} })
        is Diagram.Failed -> Column(modifier.fillMaxWidth()) {
            Failure(shown, theme, Modifier.fillMaxWidth().padding(bottom = 16.dp))
            source()
        }
        is Diagram.Drawn -> {
            val picture = shown.picture
            val place = remember { DiagramPlace() }
            var pointed by remember { mutableStateOf(false) }
            Box(
                modifier.fillMaxWidth().pointed { pointed = it }.layout { measurable, constraints ->
                    val width = constraints.maxWidth
                    val height = max((picture.height * min(density, width / picture.width)).roundToInt(), LEAST_HEIGHT.dp.roundToPx())
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    layout(width, height) { placeable.place(0, 0) }
                },
            ) {
                Canvas(picture, place, onLink, onEdit) { size, density ->
                    val scale = min(density, size.width / picture.width)
                    Standing(Offset((size.width - picture.width * scale) / 2, 0f), scale)
                }
                corner(Modifier.align(Alignment.TopEnd))
                if (pointed) Box(Modifier.align(Alignment.BottomEnd).padding(12.dp)) { ZoomBar(place, picture) }
            }
        }
    }
}

/**
 * The diagram [text] is, over a whole view: in its middle, at its own size or scaled down to fit; the wheel zooms where
 * the pointer is and a drag moves it, as a bar at its foot does. Text that is no diagram (one being typed) keeps the last, under what is wrong.
 */
@Composable
internal fun DiagramFile(text: String, theme: CodeTheme, onLink: (String) -> Unit, modifier: Modifier) {
    val look = remember(theme) { DiagramLook.of(theme) }
    var picture by remember { mutableStateOf((Diagrams.ready(text, look) as? Diagram.Drawn)?.picture) }
    var failed by remember { mutableStateOf<Diagram.Failed?>(null) }
    LaunchedEffect(text, look) {
        // A file with nothing in it yet has nothing wrong.
        if (text.isBlank()) {
            picture = null
            failed = null
            return@LaunchedEffect
        }
        when (val diagram = Diagrams.of(text, look)) {
            is Diagram.Drawn -> {
                picture = diagram.picture
                failed = null
            }
            is Diagram.Failed -> failed = diagram
        }
    }
    val place = remember { DiagramPlace() }
    Box(modifier.fillMaxSize().background(theme.palette.background).clipToBounds()) {
        picture?.let { drawn ->
            Canvas(drawn, place, onLink, onEdit = null, wheel = true) { size, density ->
                val scale = fitting(drawn, size, density)
                Standing(Offset((size.width - drawn.width * scale) / 2, (size.height - drawn.height * scale) / 2), scale)
            }
            FootBar(Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp).padding(bottom = 12.dp)) { ZoomBar(place, drawn) }
        }
        failed?.let { Failure(it, theme, Modifier.align(Alignment.TopStart).fillMaxWidth().padding(16.dp)) }
    }
}

/** How large [picture] stands in a view of [size]: at its own size, or scaled down to fit. */
private fun fitting(picture: SvgPicture, size: Size, density: Float): Float = min(density, min(size.width / picture.width, size.height / picture.height))

/** The bar over a diagram: zoom out, how large [picture] is drawn, which puts it back as it stood, and zoom in. */
@Composable
private fun ZoomBar(place: DiagramPlace, picture: SvgPicture) {
    val density = LocalDensity.current.density
    val percent by remember(place, picture, density) {
        derivedStateOf { if (place.size == IntSize.Zero) 100 else (fitting(picture, place.size.toSize(), density) * place.zoom / density * 100).roundToInt() }
    }
    DocumentBar {
        IconButton(DittoIcons.Remove, "Zoom out".loc, { place.zoomTo(place.zoom - ZOOM_STEP) }, tipSide = Side.Above)
        Button("$percent%", place::reset, kind = ButtonKind.Text, tip = "Reset".loc)
        IconButton(DittoIcons.Add, "Zoom in".loc, { place.zoomTo(place.zoom + ZOOM_STEP) }, tipSide = Side.Above)
    }
}

/**
 * [picture] where [standing] puts it, its links followed. A drag moves it once it is zoomed, and with the [wheel], which
 * zooms it, always. Where its text is edited, a press that would drag it and does not is a click, which [onEdit] takes.
 */
@Composable
private fun Canvas(picture: SvgPicture, place: DiagramPlace, onLink: (String) -> Unit, onEdit: (() -> Unit)?, wheel: Boolean = false, standing: (Size, Float) -> Standing) {
    val follow by rememberUpdatedState(onLink)
    val stands by rememberUpdatedState(standing)
    val edit by rememberUpdatedState(onEdit)
    val needsCtrl = onEdit != null
    var hand by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                place.size = IntSize(placeable.width, placeable.height)
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .let { if (hand) it.pointerHoverIcon(PointerIcon.Hand) else if (needsCtrl && place.untouched) it else it.pointerHoverIcon(PointerIcon.Default) }
            .pointerInput(picture) {
                fun link(at: Offset): String? {
                    val point = place.toPicture(at, stands(size.toSize(), density))
                    return picture.links.lastOrNull { point.x >= it.area.left && point.x <= it.area.right && point.y >= it.area.top && point.y <= it.area.bottom }?.target
                }
                awaitPointerEventScope {
                    var pressed: String? = null
                    var last: Offset? = null
                    var dragged = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        val follows = !needsCtrl || event.keyboardModifiers.let { it.isCtrlPressed || (Disk.mac && it.isMetaPressed) }
                        when (event.type) {
                            PointerEventType.Press -> {
                                if (change.isConsumed || !event.buttons.isPrimaryPressed) continue
                                pressed = if (follows) link(change.position) else null
                                val moves = wheel || !place.untouched
                                last = if (moves) change.position else null
                                dragged = false
                                if (moves || pressed != null) change.consume()
                            }
                            PointerEventType.Move, PointerEventType.Enter -> {
                                hand = follows && link(change.position) != null
                                val from = last ?: continue
                                if (!event.buttons.isPrimaryPressed) continue
                                if (!dragged && (pressed != null || needsCtrl) && (change.position - from).getDistance() < SLOP * density) continue
                                pressed = null
                                dragged = true
                                place.move(change.position - from)
                                last = change.position
                                change.consume()
                            }
                            PointerEventType.Release -> {
                                val target = pressed
                                if (target != null) {
                                    if (link(change.position) == target) follow(target)
                                } else if (last != null && !dragged) edit?.invoke()
                                pressed = null
                                last = null
                            }
                            PointerEventType.Exit -> hand = false
                            PointerEventType.Scroll -> if (wheel && !change.isConsumed) {
                                place.zoomTo(place.zoom * WHEEL.pow(-event.wheelNotches().y), change.position)
                                change.consume()
                            }
                        }
                    }
                }
            }
            .drawBehind { draw(picture, standing(size, density), place) },
    )
}

/** What Mermaid says is wrong, as GitHub says it over the text. */
@Composable
private fun Failure(failed: Diagram.Failed, theme: CodeTheme, modifier: Modifier) {
    val line = failed.line
    val text = if (line == null) failed.message else "Line {line}: {message}".loc("line" to line, "message" to failed.message)
    val colour = theme.palette.error
    Box(
        modifier.drawBehind {
            val corner = CornerRadius(6.dp.toPx())
            drawRoundRect(theme.palette.background, cornerRadius = corner)
            drawRoundRect(colour.copy(alpha = 0.1f), cornerRadius = corner)
            val line = 1.dp.toPx()
            drawRoundRect(colour.copy(alpha = 0.4f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), corner, Stroke(line))
        }.padding(horizontal = 16.dp, vertical = 12.dp),
    ) { BasicText(text, style = TextStyle(color = theme.palette.foreground, fontSize = 14.sp, lineHeight = 21.sp)) }
}

/** Tells [onChange] as the pointer comes over it, whatever in it the pointer is on, and as it leaves. */
private fun Modifier.pointed(onChange: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            when (awaitPointerEvent().type) {
                PointerEventType.Enter, PointerEventType.Move -> onChange(true)
                PointerEventType.Exit -> onChange(false)
            }
        }
    }
}

/** GitHub's: a diagram's least height, and how much a button zooms it. */
private const val LEAST_HEIGHT = 180
private const val ZOOM_STEP = 0.1f

/** How much a notch of the wheel zooms, and how far a press on a link may stray before it drags. */
private const val WHEEL = 1.15f
private const val SLOP = 4f
