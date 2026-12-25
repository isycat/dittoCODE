package ditto.ide.mermaid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.isycat.compose.ditto.Button as PartButton
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.Side
import ditto.ide.Disk
import ditto.ide.DocumentBar
import ditto.ide.ShowsText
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
 * wider, at least [LEAST_HEIGHT] tall, with buttons to zoom it while the pointer is over it. Zoomed,
 * a drag moves it. A link in it is followed by a click, or where the text is edited ([onEdit]) by Ctrl+click, as that
 * text's own are. Where the text is no diagram, what is wrong over
 * [source], as GitHub shows it.
 */
@Composable
internal fun DiagramBlock(
    code: String, theme: CodeTheme, onEdit: (() -> Unit)?, onLink: (String) -> Unit, modifier: Modifier,
    corner: @Composable (Modifier) -> Unit, source: @Composable () -> Unit,
) {
    val dark = theme.dark
    var diagram by remember { mutableStateOf<Diagram?>(null) }
    // What is drawn already shows at once; until a new one is, the last stays.
    val shown = remember(code, dark) { Diagrams.ready(code, dark) } ?: diagram
    LaunchedEffect(code, dark) { diagram = Diagrams.of(code, dark) }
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
                if (pointed) Buttons(place, theme, Modifier.align(Alignment.BottomEnd).padding(16.dp))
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
    val dark = theme.dark
    var picture by remember { mutableStateOf((Diagrams.ready(text, dark) as? Diagram.Drawn)?.picture) }
    var failed by remember { mutableStateOf<Diagram.Failed?>(null) }
    LaunchedEffect(text, dark) {
        // A file with nothing in it yet has nothing wrong.
        if (text.isBlank()) {
            picture = null
            failed = null
            return@LaunchedEffect
        }
        when (val diagram = Diagrams.of(text, dark)) {
            is Diagram.Drawn -> {
                picture = diagram.picture
                failed = null
            }
            is Diagram.Failed -> failed = diagram
        }
    }
    val place = remember { DiagramPlace() }
    val density = LocalDensity.current.density
    var standing by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // A diagram is read as text is, wherever it lies.
    ShowsText { area ->
        val drawn = picture
        val origin = standing?.takeIf { it.isAttached }?.localToRoot(Offset.Zero)
        if (drawn == null || origin == null || place.size == IntSize.Zero) false else {
            val size = place.size.toSize()
            val scale = fitting(drawn, size, density) * place.zoom
            val middle = origin + place.moved + Offset(size.width / 2, size.height / 2)
            Rect(middle - Offset(drawn.width * scale / 2, drawn.height * scale / 2), Size(drawn.width * scale, drawn.height * scale)).overlaps(area)
        }
    }
    Box(modifier.fillMaxSize().background(theme.palette.background).clipToBounds().onPlaced { standing = it }) {
        picture?.let { drawn ->
            Canvas(drawn, place, onLink, onEdit = null, wheel = true) { size, density ->
                val scale = fitting(drawn, size, density)
                Standing(Offset((size.width - drawn.width * scale) / 2, (size.height - drawn.height * scale) / 2), scale)
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)) { ZoomBar(place, drawn) }
        }
        failed?.let { Failure(it, theme, Modifier.align(Alignment.TopStart).fillMaxWidth().padding(16.dp)) }
    }
}

/** How large [picture] stands in a view of [size]: at its own size, or scaled down to fit. */
private fun fitting(picture: SvgPicture, size: Size, density: Float): Float = min(density, min(size.width / picture.width, size.height / picture.height))

/** The bar over a diagram's file: zoom out, how large [picture] is drawn, which puts it back as it stood, and zoom in. */
@Composable
private fun ZoomBar(place: DiagramPlace, picture: SvgPicture) {
    val density = LocalDensity.current.density
    val percent by remember(place, picture, density) {
        derivedStateOf { if (place.size == IntSize.Zero) 100 else (fitting(picture, place.size.toSize(), density) * place.zoom / density * 100).roundToInt() }
    }
    DocumentBar {
        IconButton(DittoIcons.Remove, "Zoom out".loc, { place.zoomTo(place.zoom - ZOOM_STEP) }, tipSide = Side.Above)
        PartButton("$percent%", place::reset, kind = ButtonKind.Text, tip = "Reset".loc)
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

/** The buttons over a diagram among text, there only while the pointer is over it: zoom out, reset, zoom in. */
@Composable
private fun Buttons(place: DiagramPlace, theme: CodeTheme, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(GAP.dp)) {
        Button(ZOOM_OUT, "Zoom out".loc, theme) { place.zoomTo(place.zoom - ZOOM_STEP) }
        Button(RESET, "Reset".loc, theme) { place.reset() }
        Button(ZOOM_IN, "Zoom in".loc, theme) { place.zoomTo(place.zoom + ZOOM_STEP) }
    }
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

@Composable
private fun Button(icon: Path, name: String, theme: CodeTheme, onClick: () -> Unit) {
    var hovered by remember { mutableStateOf(false) }
    val click by rememberUpdatedState(onClick)
    val background = theme.palette.background
    val foreground = theme.palette.foreground
    Box(
        Modifier.size(WIDE.dp, TALL.dp)
            .pointerHoverIcon(PointerIcon.Default)
            .semantics { contentDescription = name }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> hovered = true
                            PointerEventType.Exit -> hovered = false
                            PointerEventType.Press -> {
                                event.changes.forEach { it.consume() }
                                if (event.buttons.isPrimaryPressed) click()
                            }
                        }
                    }
                }
            }
            .drawBehind {
                val unit = 1.dp.toPx()
                val corner = CornerRadius(6 * unit)
                drawRoundRect(foreground.copy(alpha = if (hovered) 0.14f else 0.07f).compositeOver(background), cornerRadius = corner)
                drawRoundRect(foreground.copy(alpha = 0.2f), Offset(unit / 2, unit / 2), Size(size.width - unit, size.height - unit), corner, Stroke(unit))
                translate((size.width - 16 * unit) / 2, (size.height - 16 * unit) / 2) {
                    scale(unit, unit, pivot = Offset.Zero) { drawPath(icon, foreground) }
                }
            },
    )
}

/** GitHub's: a diagram's least height, how much a button zooms it, and the buttons' size and gap (`.2em`). */
private const val LEAST_HEIGHT = 180
private const val ZOOM_STEP = 0.1f
private const val WIDE = 32
private const val TALL = 28
private const val GAP = 3.2f

/** How much a notch of the wheel zooms, and how far a press on a link may stray before it drags. */
private const val WHEEL = 1.15f
private const val SLOP = 4f

private fun icon(path: String): Path = PathParser().parsePathString(path).toPath()

/** GitHub's octicons, 16 px (MIT): zoom-in, zoom-out and sync. */
private val ZOOM_IN = icon("M3.75 7.5a.75.75 0 0 1 .75-.75h2.25V4.5a.75.75 0 0 1 1.5 0v2.25h2.25a.75.75 0 0 1 0 1.5H8.25v2.25a.75.75 0 0 1-1.5 0V8.25H4.5a.75.75 0 0 1-.75-.75ZM7.5 0a7.5 7.5 0 0 1 5.807 12.247l2.473 2.473a.749.749 0 1 1-1.06 1.06l-2.473-2.473A7.5 7.5 0 1 1 7.5 0Zm-6 7.5a6 6 0 1 0 12 0 6 6 0 0 0-12 0Z")
private val ZOOM_OUT = icon("M4.5 6.75h6a.75.75 0 0 1 0 1.5h-6a.75.75 0 0 1 0-1.5ZM0 7.5a7.5 7.5 0 1 1 13.307 4.747l2.473 2.473a.749.749 0 1 1-1.06 1.06l-2.473-2.473A7.5 7.5 0 0 1 0 7.5Zm7.5-6a6 6 0 1 0 0 12 6 6 0 0 0 0-12Z")
private val RESET = icon("M1.705 8.005a.75.75 0 0 1 .834.656 5.5 5.5 0 0 0 9.592 2.97l-1.204-1.204a.25.25 0 0 1 .177-.427h3.646a.25.25 0 0 1 .25.25v3.646a.25.25 0 0 1-.427.177l-1.38-1.38A7.002 7.002 0 0 1 1.05 8.84a.75.75 0 0 1 .656-.834ZM8 2.5a5.487 5.487 0 0 0-4.131 1.869l1.204 1.204A.25.25 0 0 1 4.896 6H1.25A.25.25 0 0 1 1 5.75V2.104a.25.25 0 0 1 .427-.177l1.38 1.38A7.002 7.002 0 0 1 14.95 7.16a.75.75 0 0 1-1.49.178A5.5 5.5 0 0 0 8 2.5Z")
