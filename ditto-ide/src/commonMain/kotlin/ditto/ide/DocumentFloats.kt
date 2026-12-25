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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Choice
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.FloatingContent
import com.isycat.compose.ditto.ViewSwitch
import com.isycat.compose.ditto.floating
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import toolkit.text.loc

/**
 * Whether what floats over a document is in use: the pointer or the keys are on it. It is drawn at half strength until
 * then ([resting]), as the document is what is read, and fainter yet over text, so both can be made out. Kept above what it is for where that moves from pane to pane.
 */
class Resting internal constructor(internal val source: MutableInteractionSource, internal val strength: State<Float>, internal val focused: (Boolean) -> Unit) {
    /** Where it stands in the window's content; null until it is laid out. */
    internal var area: Rect? by mutableStateOf(null)
}

@Composable
fun rememberResting(): Resting {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val byKeys = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    var overText by remember { mutableStateOf(false) }
    val strength = animateFloatAsState(if (hovered || focused && byKeys) 1f else if (overText) OVER_TEXT else AT_REST, tween(150))
    val resting = remember(source, strength) { Resting(source, strength) { focused = it } }
    val beneath = LocalTextBeneath.current
    LaunchedEffect(resting, beneath) {
        if (beneath != null) snapshotFlow { resting.area?.let(beneath::within) == true }.collectLatest { over ->
            // Text scrolled past beneath it, with gaps between the lines, doesn't make it flicker.
            if (!over) delay(CLEAR_FOR)
            overText = over
        }
    }
    return resting
}

/** At [resting]'s strength while it is not in use, its shadow too, which reaches past its bounds. */
fun Modifier.resting(resting: Resting): Modifier = hoverable(resting.source).onFocusChanged { resting.focused(it.hasFocus) }.onGloballyPositioned { resting.area = it.boundsInRoot() }.drawWithContent {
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

private const val AT_REST = 0.5f

/** Over text, which is to be read through it. */
private const val OVER_TEXT = 0.2f

/** How long no text has been beneath it before it is drawn at [AT_REST] again, in milliseconds. */
private const val CLEAR_FOR = 400L

/** How far a floating bar's shadow reaches past it. */
private val SHADOW = 32.dp
