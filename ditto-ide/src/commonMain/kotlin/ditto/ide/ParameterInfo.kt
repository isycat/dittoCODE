package ditto.ide

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.Place
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import toolkit.ui.EditorPopup
import toolkit.ui.Theme

/**
 * What a call can be given, as IntelliJ's Parameter Info shows it: each of the callee's [signatures] (its overloads), the
 * one the call's arguments fit [chosen].
 */
class ParameterInfo(val signatures: List<Signature>, val chosen: Int = 0) {
    /**
     * One signature: its parameters as [text] shows them (`width: Int, height: Int = 0`, empty for none), each one's
     * [parameters] range in it, and which of them the argument at the caret goes to ([active]; -1 for none).
     */
    class Signature(val text: String, val parameters: List<IntRange>, val active: Int)
}

/**
 * Parameter Info over a code editor, as IntelliJ's (Ctrl+P, and as a call's `(` is typed): what the call round the caret
 * can be given, above its line, the parameter the caret's argument goes to in bold; it follows the caret and the text,
 * and closes where the caret leaves the call, at Esc, or where [ask] says nothing.
 */
class ParameterInfoState(
    private val editor: CodeEditor,
    private val scope: CoroutineScope,
    /** What the call round a place can be given; null where the place is in no call. */
    private val ask: suspend (Place) -> ParameterInfo?,
) {
    /** Shown: [info], above the line of [at], for the text at [revision] and the caret at [caret]. */
    class Shown(val info: ParameterInfo, val at: Place, val revision: Long, val caret: Place)

    var shown by mutableStateOf<Shown?>(null)
        private set

    private var asking: Job? = null

    /** Shows it for the call round the caret; nothing where it is in none. */
    fun show(): Job {
        val caret = editor.primary.caret
        val revision = editor.revision
        asking?.cancel()
        return scope.launch {
            val info = ask(caret)
            if (editor.revision != revision || editor.primary.caret != caret) return@launch
            // It stays where it opened while it follows the caret along the call, as IntelliJ's does.
            shown = info?.takeIf { it.signatures.isNotEmpty() }?.let { Shown(it, shown?.at?.takeIf { at -> at.line == caret.line } ?: caret, revision, caret) }
        }.also { asking = it }
    }

    fun close() {
        asking?.cancel()
        shown = null
    }

    /** Asks again as the caret or the text moves while it shows. */
    suspend fun follow() {
        snapshotFlow { editor.revision to editor.primary }.collect { (revision, primary) ->
            val now = shown ?: return@collect
            if (now.revision == revision && now.caret == primary.caret) return@collect
            if (!primary.empty || editor.selections.size > 1) close() else show()
        }
    }

    /** A call's `(` typed shows it, as IntelliJ's does. */
    fun typed(text: String) {
        if (text == "(" && editor.selections.size == 1) show()
    }

    /** Esc closes it. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || shown == null || event.key != Key.Escape) return false
        close()
        return true
    }

    /** Above the line it opened on, at the caret it opened at, as IntelliJ draws it over the call; under it where the window has no room above for all of it. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        val now = shown ?: return
        val above = layout.caretRect(now.at)
        val measurer = rememberTextMeasurer(cacheSize = 1)
        val style = Theme.type.small
        val row = remember(measurer, style) { measurer.measure("a", style).size.height }
        val tall = with(LocalDensity.current) { row * now.info.signatures.size + (CARD_PADDING * 2).roundToPx() }
        var top by remember { mutableFloatStateOf(0f) }
        Box(Modifier.onGloballyPositioned { top = it.positionInWindow().y })
        if (tall + 2 > top + above.top) return PopupAt(layout, now.at) { ParameterInfoContent(now.info) }
        // Bottom-aligned to the view, so moved up from its bottom to the line's top.
        EditorPopup(offset = IntOffset(above.left.toInt(), (above.top - 2 - layout.visibleHeight).toInt()), alignment = Alignment.BottomStart) {
            ParameterInfoContent(now.info)
        }
    }
}

/** The room over and under a card's signatures. */
private val CARD_PADDING = 7.dp

/** Each signature on its line, the parameter the caret's argument goes to in bold; the signature that fits, in the text's colour, others dimmer. */
@Composable
fun ParameterInfoContent(info: ParameterInfo) {
    val colors = Theme.colors
    FloatingCard(Modifier.padding(horizontal = 10.dp, vertical = CARD_PADDING)) {
        for ((index, signature) in info.signatures.withIndex()) {
            val style = Theme.type.small.copy(color = if (index == info.chosen) colors.text else colors.textSecondary)
            BasicText(annotated(signature), style = style)
        }
    }
}

/** [signature]'s text, its active parameter bold; `<no parameters>` for none, as IntelliJ says it. */
internal fun annotated(signature: ParameterInfo.Signature): AnnotatedString {
    if (signature.text.isEmpty()) return AnnotatedString("<no parameters>")
    val active = signature.parameters.getOrNull(signature.active) ?: return AnnotatedString(signature.text)
    return AnnotatedString.Builder(signature.text).apply { addStyle(SpanStyle(fontWeight = FontWeight.Bold), active.first, active.last + 1) }.toAnnotatedString()
}
