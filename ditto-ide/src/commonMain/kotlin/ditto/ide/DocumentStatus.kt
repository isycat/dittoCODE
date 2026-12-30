package ditto.ide

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import toolkit.text.loc
import toolkit.ui.Label
import toolkit.ui.Theme

/**
 * Whether a code document says where its caret is and how its file is written in a [StatusPill] over its text, as it does
 * by default. A program that says so in its window's own status line ([DocumentStatus]) provides false round its work
 * area; where it does not, as in a window a tab was dragged out to, the pill stays.
 */
val LocalStatusPill = staticCompositionLocalOf { true }

/**
 * What the [StatusPill] says of [document], in one line for the status line of the program that embeds it: what a
 * refactoring under way asks, the caret's line and column (or what the table shown says), the encoding, the line ends and
 * the language. What can be changed opens its menu there. It has no ground of its own, and is as wide as its parts; where
 * there is less room, the refactoring's words are cut first.
 *
 * A press on it gives the document the keyboard, so typing goes on in it once a menu closes. [onPress] is for what the
 * program itself keeps of where the keys go: on the editor-module host, `{ documents.keysToFront = true }`.
 */
@Composable
fun DocumentStatus(document: CodeDocument, modifier: Modifier = Modifier, onPress: () -> Unit = {}) {
    Row(
        modifier.givesKeyboard(document, onPress),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f, fill = false)) { CompositionLocalProvider(LocalStatusOneLine provides true) { document.analysis?.Status() } }
        DocumentPlace(document)
        DocumentFacts(document)
    }
}

/** Gives [document] the keyboard at a press on it, before what is pressed opens, so a menu closed again leaves it there; then [onPress]. */
@Composable
internal fun Modifier.givesKeyboard(document: CodeDocument, onPress: () -> Unit = {}): Modifier {
    val pressed by rememberUpdatedState(onPress)
    return pointerInput(document) {
        awaitPointerEventScope {
            while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) {
                document.takeKeyboard()
                pressed()
            }
        }
    }
}

/** Where the caret is in [document], or what the view shown says in its place. */
@Composable
internal fun DocumentPlace(document: CodeDocument) {
    val caret = document.editor.primary.caret
    if ((document.modes?.shownView as? CodeDocumentView)?.Status() != true) StatusText("Ln {line}, Col {column}".loc("line" to caret.line + 1, "column" to caret.column + 1))
}

/** How many carets [document] has where it has several, how its file is written, and its language. */
@Composable
internal fun DocumentFacts(document: CodeDocument) {
    val editor = document.editor
    val language = editor.language
    val module = LanguageModule.of(language)
    if (editor.selections.size > 1) StatusText("{count} caret".loc(editor.selections.size, "{count} carets"))
    // Whether it is saved its tab's mark says (ux-standards W8).
    module?.StatusEnd(document)
    StatusText(document.encoding.label)
    StatusText(if (editor.buffer.lineSeparator == "\r\n") "CRLF" else "LF")
    LanguageStatus(module?.nameIn(language, document.file.name) ?: language.displayName, language, document.languageChosen, document.file, document::chooseLanguage)
}

/** One part of a [StatusPill], or of a [DocumentStatus]. */
@Composable
fun StatusText(text: String, modifier: Modifier = Modifier, color: Color = Theme.colors.textSecondary) =
    Label(text, modifier.padding(horizontal = 5.dp, vertical = 1.dp), style = Theme.type.small, color = color)
