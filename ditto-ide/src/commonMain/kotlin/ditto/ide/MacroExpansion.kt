package ditto.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.Theme
import toolkit.ui.popupShadow
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeThemes
import ditto.ide.code.Place

/** A macro call's expansion: the macro's [name] and the code it expands to, as its language's tools give it. */
class MacroExpansion(val name: String, val code: String)

/**
 * A macro call's recursive expansion, as RustRover's and VS Code's rust-analyzer show it: asked for the call round the
 * caret, shown under its line, read-only, coloured as the file's language, as wide and tall as its code up to a size,
 * then scrolled; its text can be selected and copied. It closes on Esc, a press outside it, or as the caret or the text
 * moves.
 */
class MacroExpansionState(
    private val editor: CodeEditor,
    private val scope: CoroutineScope,
    /** The expansion of the macro call round a place; null where the place is in none. */
    private val ask: suspend (Place) -> MacroExpansion?,
) {
    /** Shown: [expansion], under the line of [at], for the text at [revision] and the caret at [caret]. */
    class Shown(val expansion: MacroExpansion, val at: Place, val revision: Long, val caret: Place)

    var shown by mutableStateOf<Shown?>(null)
        private set

    private var asking: Job? = null

    /** Shows the expansion of the macro call at [place]; says so where there is none. */
    fun show(place: Place): Job {
        val revision = editor.revision
        val caret = editor.primary.caret
        asking?.cancel()
        return scope.launch {
            val expansion = ask(place)
            if (editor.revision != revision || editor.primary.caret != caret) return@launch
            if (expansion == null) {
                editor.hint = "No macro call here"
                return@launch
            }
            shown = Shown(expansion, place, revision, caret)
        }.also { asking = it }
    }

    fun close() {
        asking?.cancel()
        shown = null
    }

    /** Closes as the caret or the text moves. */
    suspend fun follow() {
        snapshotFlow { editor.revision to editor.primary.caret }.collect { (revision, caret) ->
            val now = shown ?: return@collect
            if (revision != now.revision || caret != now.caret) close()
        }
    }

    /** Esc closes it. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || shown == null || event.key != Key.Escape) return false
        close()
        return true
    }

    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        val now = shown ?: return
        val under = layout.caretRect(now.at)
        EditorPopup(offset = IntOffset(under.left.toInt(), (under.bottom + 2).toInt()), onDismissRequest = ::close) {
            MacroExpansionContent(now.expansion)
        }
    }
}

/** The expansion's heading and its code, coloured as the editor's language. */
@Composable
fun MacroExpansionContent(expansion: MacroExpansion, language: ditto.ide.code.Language = ditto.ide.code.languages.RustLanguage) {
    val colors = Theme.colors
    val theme = CodeThemes.current
    val code = remember(expansion, theme) { ditto.ide.markdown.colour(expansion.code, language, theme) }
    Column(
        // On the code's own background, as its colours are made for it.
        Modifier.popupShadow(6.dp).background(theme.palette.background, toolkit.ui.Shape).border(1.dp, colors.borderStrong, toolkit.ui.Shape)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Label("Recursive expansion of {name}!".loc("name" to expansion.name), style = Theme.type.small, color = colors.textSecondary)
        Spacer(Modifier.height(4.dp))
        SelectionContainer {
            BasicText(
                code,
                Modifier.widthIn(max = 760.dp).heightIn(max = 480.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()),
                style = Theme.type.mono.copy(color = theme.palette.foreground), softWrap = false,
            )
        }
    }
}
