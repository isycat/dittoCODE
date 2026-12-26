package ditto.ide

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Choice
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.FloatingContent
import com.isycat.compose.ditto.ViewSwitch
import com.isycat.compose.ditto.floating
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import kotlin.math.roundToInt
import toolkit.text.loc
import toolkit.ui.Label
import toolkit.ui.Theme

/**
 * Whether what floats over a document is in use: the pointer or the keys are on it. It is drawn at half strength until
 * then ([resting]), as the document is what is read. Kept above what it is for where that moves from pane to pane.
 */
class Resting internal constructor(internal val source: MutableInteractionSource, internal val strength: State<Float>, internal val focused: (Boolean) -> Unit)

@Composable
fun rememberResting(): Resting {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val byKeys = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val strength = animateFloatAsState(if (hovered || focused && byKeys) 1f else AT_REST, tween(150))
    return remember(source, strength) { Resting(source, strength) { focused = it } }
}

/** Half strength while [resting] is not in use, its shadow too, which reaches past its bounds. */
fun Modifier.resting(resting: Resting): Modifier = hoverable(resting.source).onFocusChanged { resting.focused(it.hasFocus) }.drawWithContent {
    val strength = resting.strength.value
    if (strength >= 1f) return@drawWithContent drawContent()
    val beyond = SHADOW.toPx()
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(-beyond, -beyond, size.width + beyond, size.height + beyond), Paint().apply { alpha = strength })
        drawContent()
        canvas.restore()
    }
}

/** A bar of a document's own tools, floating over its foot ([LanguageModule.Floating]). */
@Composable
fun DocumentBar(tools: @Composable RowScope.() -> Unit) = DittoParts {
    Row(
        Modifier.resting(rememberResting()).floating(Floating.Bar).height(46.dp).padding(horizontal = 6.dp),
        Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
    ) { FloatingContent { tools() } }
}

/**
 * What stands at a document's foot, so that each part keeps clear of the others: its [StatusPill] lies at the bottom
 * right, left of a panel of found places, and a [DocumentBar] in the middle ([FootBar]), or beside the pill or over it.
 * [panelLeft] says where such a panel begins in the window; null while none shows.
 */
class DocumentFoot internal constructor(internal val panelLeft: () -> Float? = { null }) {
    /** Where the pill lies in the window; null where there is none. */
    internal var status by mutableStateOf<Rect?>(null)

    /** How far the pill reaches in from the bottom right of the text under it, its margins with it; null where there is none. */
    internal fun corner(density: Density): Size? = status?.let { with(density) { Size(it.width + FOOT_END.toPx() + FOOT_GAP.toPx(), it.height + FOOT_BOTTOM.toPx()) } }

    /** How far the bar stands over its place, the pill under it: room a view leaves under its end besides [BAR_ROOM]. */
    var lift by mutableStateOf(0.dp)
        internal set
}

/** The [DocumentFoot] of the document a view is drawn in. */
val LocalDocumentFoot = staticCompositionLocalOf { DocumentFoot() }

/** A [DocumentBar] in the middle of a document's foot, 12 over its end: left of the [StatusPill] where the two would meet, or over it where there is no room. */
@Composable
fun FootBar(modifier: Modifier = Modifier, bar: @Composable () -> Unit) {
    val foot = LocalDocumentFoot.current
    var left by remember { mutableFloatStateOf(0f) }
    DisposableEffect(foot) { onDispose { foot.lift = 0.dp } }
    Box(modifier.onGloballyPositioned { left = it.positionInRoot().x }.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = constraints.maxWidth
        val middle = (width - placeable.width) / 2
        val gap = FOOT_GAP.roundToPx()
        val status = foot.status
        val meets = status != null && placeable.width > 0 && middle + placeable.width + gap > status.left - left && middle - gap < status.right - left
        val beside = if (status != null && meets) (status.left - left).roundToInt() - gap - placeable.width else middle
        val lift = if (status != null && beside < 0) status.height.roundToInt() + gap else 0
        layout(width, placeable.height + lift) {
            foot.lift = lift.toDp()
            placeable.place(if (lift > 0) middle else beside, 0)
        }
    }) { bar() }
}

/**
 * What is said of a document, in a pill floating at the bottom right of its text: where the caret is, how the file is
 * written, its language. Each part is a [StatusText] or as wide; they wrap where the document is narrow.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.StatusPill(parts: @Composable () -> Unit) {
    val foot = LocalDocumentFoot.current
    var left by remember { mutableFloatStateOf(0f) }
    DisposableEffect(foot) { onDispose { foot.status = null } }
    PartsBox(
        Modifier.align(Alignment.BottomEnd).padding(bottom = FOOT_BOTTOM).onGloballyPositioned { left = it.positionInRoot().x }.layout { measurable, constraints ->
            val margin = FOOT_END.roundToPx()
            val end = constraints.maxWidth - margin
            val clear = foot.panelLeft()?.let { (it - left).roundToInt() - FOOT_GAP.roundToPx() }
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = (end - margin).coerceAtLeast(0)))
            // Beside the panel where there is room, else under it.
            val right = if (clear != null && clear < end && clear >= placeable.width) clear else end
            layout(constraints.maxWidth, placeable.height) { placeable.place(right - placeable.width, 0) }
        }.onGloballyPositioned { foot.status = it.boundsInRoot() },
    ) {
        FlowRow(
            Modifier.takesPointer().floating(Floating.Bar, RoundedCornerShape(10.dp)).heightIn(min = 30.dp).padding(horizontal = 8.dp, vertical = 5.dp),
            Arrangement.spacedBy(4.dp, Alignment.End), Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) { FloatingContent { parts() } }
    }
}

/** One part of a [StatusPill]. */
@Composable
fun StatusText(text: String, modifier: Modifier = Modifier, color: Color = Theme.colors.textSecondary) =
    Label(text, modifier.padding(horizontal = 5.dp, vertical = 1.dp), style = Theme.type.small, color = color)

/** Which of its ways a document shows, floating at the top right of its pane; [chosen] once one is pressed. */
@Composable
internal fun DocumentSwitch(modes: DocumentModes, resting: Resting, chosen: () -> Unit) = DittoParts {
    val choices = modes.order.map { mode ->
        when (mode) {
            DocumentMode.Source -> Choice<DocumentMode>(mode, "Source".loc, tip = modes.sourceTip ?: "Edit it as it is written".loc)
            DocumentMode.Split -> Choice<DocumentMode>(mode, "Split".loc, tip = "Edit it as it is written, with its preview beside".loc)
            is DocumentMode.View -> Choice<DocumentMode>(mode, mode.view.name, tip = mode.view.tip)
        }
    }
    ViewSwitch(choices, modes.mode, { modes.choose(it); chosen() }, Modifier.resting(resting))
}

/**
 * The empty room over a document's first line where its [DocumentSwitch] floats, as tall as that with its margins: part of
 * what scrolls, so the text starts clear of it. None where a view is drawn with no switch.
 */
val LocalSwitchRoom = staticCompositionLocalOf { 0.dp }

/** How far the [DocumentSwitch] over a view reaches in from the view's right, with its margins; none where there is none. */
val LocalSwitchReach = staticCompositionLocalOf { 0.dp }

/** The switch's height, and 12 over and under it. */
internal val SWITCH_ROOM = 60.dp

/** The empty room under a document's last line where a [DocumentBar] floats: its height, and 12 over and under it. */
val BAR_ROOM = 70.dp

/** The empty room a view leaves under its end for the [StatusPill] over it; none where the pill lies over the source beside it. */
val LocalStatusRoom = staticCompositionLocalOf { 0.dp }

/** The empty room under a view's end where the [StatusPill] floats: its height, and 12 over and under it. */
internal val STATUS_ROOM = 54.dp

/** The room between what stands side by side at a document's foot. */
private val FOOT_GAP = 8.dp

/** The pill's distance from the document's right, as the switch's: clear of the scroll bar. */
private val FOOT_END = 20.dp

/** Its distance from the document's foot, as a [DocumentBar]'s. */
private val FOOT_BOTTOM = 12.dp

private const val AT_REST = 0.5f

/** How far a floating bar's shadow reaches past it. */
private val SHADOW = 32.dp
