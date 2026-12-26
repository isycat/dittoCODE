package ditto.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeColours
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeThemes
import ditto.ide.code.Language
import ditto.ide.code.Selection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import toolkit.appshell.keys.KeyHold
import toolkit.text.loc
import toolkit.ui.Theme
import toolkit.ui.popupShadow

/**
 * Inspect: what the code at the caret or selected is ([Inspection]), shown at its line. Its key tapped shows it until Esc, a
 * press, another key, or its own again, scrolling with the text; held, only while it is held. The key is Alt by itself
 * ([hold]) until the person chooses another ([key]). As Alt begins other keys, nothing shows or scrolls until it is let go
 * of or has been held.
 */
class InspectState(
    private val editor: CodeEditor,
    private val scope: CoroutineScope,
    private val ask: suspend (Selection) -> Inspection?,
) {
    /** Shown: [inspection] of what is at [at], in the text at [revision]. */
    class Shown(val inspection: Inspection, val at: Selection, val revision: Long)

    var shown by mutableStateOf<Shown?>(null)
        private set

    private var asking: Job? = null
    private var holding: Job? = null

    /** The key that is down for it; null while none is. */
    private var held: Key? = null

    /** Whether the key has been down long enough to only peek. */
    private var peeking = false

    /** Shows it for what is at the caret, and says so where there is nothing to say of that. */
    fun show() {
        close()
        editor.reveal()
        val at = editor.primary
        val revision = editor.revision
        asking = scope.launch {
            val inspection = ask(at)
            if (editor.revision != revision || editor.primary != at) return@launch
            if (inspection == null) editor.hint = NOTHING else shown = Shown(inspection, at, revision)
        }
    }

    /** Puts it away, or no longer waits for it. */
    fun close() {
        asking?.cancel()
        asking = null
        shown = null
    }

    /** Closes as the caret or the text moves. */
    suspend fun follow() {
        snapshotFlow { editor.revision to editor.primary }.collect { (revision, at) ->
            val now = shown ?: return@collect
            if (revision != now.revision || at != now.at) close()
        }
    }

    /** What a modifier key bound to it alone does. */
    val hold = KeyHold(pressed = ::pressed, cancelled = ::interrupted, released = ::released)

    /** Its key went down: puts it away where it stands, else shows it once the key has been held. */
    fun pressed() {
        val stands = shown != null
        cancelled()
        close()
        if (stands) return
        holding = scope.launch {
            delay(PEEK_MILLIS)
            peeking = true
            show()
        }
    }

    /** Its key was let go of: a tap shows it, and what was peeked at goes. */
    fun released() {
        val tapped = holding != null && !peeking
        if (peeking) putAway()
        cancelled()
        if (tapped) show()
    }

    /** Its key turned out to be part of something else, or was lost sight of: what it showed goes. */
    fun interrupted() {
        if (peeking) putAway()
        cancelled()
    }

    private fun putAway() {
        close()
        if (editor.hint == NOTHING) editor.hint = null
    }

    private fun cancelled() {
        holding?.cancel()
        holding = null
        held = null
        peeking = false
    }

    /** Takes the editor's keys: [its] says whether one is Inspect's. True where the key went to it. */
    fun key(event: KeyEvent, its: (KeyEvent) -> Boolean): Boolean {
        val down = held
        return when (event.type) {
            KeyEventType.KeyUp -> (down != null && event.key == down).also { if (it) released() }
            KeyEventType.KeyDown -> when {
                // A key held down says so again and again.
                event.key == down -> true
                its(event) -> { pressed(); held = event.key; true }
                event.key in MODIFIERS -> false
                else -> {
                    val stood = shown != null
                    interrupted()
                    close()
                    stood && event.key == Key.Escape
                }
            }
            else -> false
        }
    }

    companion object {
        /** How long its key is down before it is held rather than tapped. */
        const val PEEK_MILLIS = 250L
        private const val NOTHING = "Nothing to inspect here"
        private val MODIFIERS = setOf(Key.CtrlLeft, Key.CtrlRight, Key.ShiftLeft, Key.ShiftRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight)
    }
}

/**
 * [inspection] as resting the pointer on a name and Inspect show it: the type first, then the declaration, both coloured
 * as [language], where it is ([onPlace] goes there), and its documentation. Scrolled past a size.
 */
@Composable
fun InspectionContent(inspection: Inspection, language: Language, onPlace: (() -> Unit)? = null) {
    val theme = CodeThemes.current
    val text = theme.palette.foreground
    val muted = text.copy(alpha = 0.65f)
    val code = Theme.type.mono.copy(color = text)
    Column(
        // On the code's own background, as its colours are made for it.
        Modifier.popupShadow(6.dp).background(theme.palette.background, toolkit.ui.Shape).border(1.dp, Theme.colors.borderStrong, toolkit.ui.Shape)
            .widthIn(max = 640.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        inspection.type?.let { type -> BasicText(remember(type, theme) { CodeColours.of(type, language, theme) }, style = code.copy(fontWeight = FontWeight.Bold)) }
        inspection.declaration?.let { declaration -> BasicText(remember(declaration, theme) { CodeColours.of(declaration, language, theme) }, style = code) }
        inspection.place?.let { place ->
            val goes = if (onPlace == null) Modifier else
                Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Go to definition".loc, onClick = onPlace)
            BasicText(place, goes, style = Theme.type.small.copy(color = muted))
        }
        inspection.documentation?.let { BasicText(it, style = Theme.type.small.copy(color = text)) }
    }
}
