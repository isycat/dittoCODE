package ditto.ide

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Choice
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.FloatingContent
import com.isycat.compose.ditto.ViewSwitch
import com.isycat.compose.ditto.floating
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import toolkit.text.loc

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

private const val AT_REST = 0.5f

/** How far a floating bar's shadow reaches past it. */
private val SHADOW = 32.dp
