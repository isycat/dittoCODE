package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection

/**
 * Completion of the word at the caret, working as Kotlin's and Rust's do, for a language whose names its own reading
 * finds: Slang's (its module's), YAML's aliases ([ditto.ide.yaml.YamlAnchors]). [offers] gives, for the text and
 * the caret's offset, where the word starts and what completes it; [opens] the characters that, typed, open it; [part]
 * those a word holds. ↑↓ choose, Enter or Tab completes, Esc closes, Ctrl+Shift+Space opens.
 */
class WordCompletion private constructor(
    private val editor: CodeEditor,
    private val opens: (Char) -> Boolean,
    private val part: (Char) -> Boolean,
    private val offers: (CharSequence, Int) -> Pair<Int, List<CompletionItem>>?,
    private val asLines: Boolean,
) {
    constructor(
        editor: CodeEditor,
        opens: (Char) -> Boolean,
        part: (Char) -> Boolean,
        offers: (String, Int) -> Pair<Int, List<CompletionItem>>?,
    ) : this(editor, opens, part, { text, offset -> offers(text.toString(), offset) }, asLines = false)
    /** Completion open at the caret: the offers, the one chosen (by the person, where they [moved] to it), where the word starts, and the text and caret it is for. */
    class Open(val offers: List<CompletionItem>, val starts: Place, val revision: Long, val caret: Place, val chosen: Int = 0, val moved: Boolean = false)

    var open by mutableStateOf<Open?>(null)
        private set

    /** Opens completion for the word at the caret, or closes it where there is nothing to offer. */
    fun offer() {
        val primary = editor.primary
        if (!primary.empty || editor.selections.size > 1) return close()
        val caret = primary.caret
        val text: CharSequence = if (asLines) ditto.ide.code.LinesText(editor.buffer.snapshot(), editor.buffer.length) else editor.text
        val offset = editor.buffer.offsetOf(caret)
        val (start, found) = offers(text, offset) ?: return close()
        val typed = text.subSequence(start, offset).toString()
        val matching = found.filter { it.text != typed && ditto.ide.code.completionMatches(it.text, typed) }
        if (matching.isEmpty()) return close()
        // The offer a person moved to stays chosen where it is still offered; else the best is.
        val moved = open?.takeIf { it.moved }?.let { old -> matching.indexOfFirst { it.text == old.offers.getOrNull(old.chosen)?.text } }?.takeIf { it >= 0 }
        open = Open(matching, editor.buffer.placeOf(start), editor.revision, caret, moved ?: 0, moved != null)
    }

    fun close() {
        open = null
    }

    /** Puts [offer] in place of the word, up to its end with [wholeWord]. */
    fun accept(offer: CompletionItem, wholeWord: Boolean = false) {
        val now = open ?: return
        val caret = editor.primary.caret
        val line = editor.buffer.line(caret.line)
        var to = caret.column
        if (wholeWord) while (to < line.length && part(line[to])) to++
        val end = Place(caret.line, now.starts.column + offer.text.length)
        editor.change(EditKind.COMPLETE, listOf(CodeEditor.Replacement(now.starts, Place(caret.line, to), offer.text)), listOf(Selection(end, end)))
        close()
    }

    /** Follows the caret while open: closes once it leaves the word, and offers again as the word changes. */
    suspend fun follow() {
        snapshotFlow { editor.revision to editor.primary }.collect { (revision, primary) ->
            val now = open ?: return@collect
            if (now.revision == revision && now.caret == primary.caret && primary.empty) return@collect
            val caret = primary.caret
            if (primary.empty && caret.line == now.starts.line && caret.column >= now.starts.column && revision != now.revision) offer() else close()
        }
    }

    /** What text typed does: opens completion on a character that [opens] it; closes it on one no word holds. */
    fun typed(text: String) {
        val c = text.singleOrNull()
        when {
            c == null -> close()
            open == null && opens(c) -> offer()
            open != null && !part(c) && !opens(c) -> close()
        }
    }

    /** The keys completion takes: choosing, completing and closing while open; Ctrl+Shift+Space to open. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
        val now = open
        if (now != null) {
            val nextChosen = when (event.key) {
                Key.DirectionDown -> (now.chosen + 1) % now.offers.size
                Key.DirectionUp -> (now.chosen - 1 + now.offers.size) % now.offers.size
                Key.PageDown -> (now.chosen + COMPLETION_ROWS).coerceIn(0, now.offers.lastIndex)
                Key.PageUp -> (now.chosen - COMPLETION_ROWS).coerceIn(0, now.offers.lastIndex)
                else -> -1
            }
            if (nextChosen >= 0) {
                open = Open(now.offers, now.starts, now.revision, now.caret, nextChosen, moved = true)
                return true
            }
            when (event.key) {
                Key.Enter, Key.NumPadEnter -> { accept(now.offers[now.chosen]); return true }
                Key.Tab -> { accept(now.offers[now.chosen], wholeWord = true); return true }
                Key.Escape -> { close(); return true }
                Key.DirectionLeft, Key.DirectionRight, Key.MoveHome, Key.MoveEnd -> close()
            }
        }
        if (control && event.isShiftPressed && event.key == Key.Spacebar && CodeEditor.COMPLETE !in editor.keymapCommands) {
            offer()
            return true
        }
        return false
    }

    companion object {
        /** Reads the editor buffer through [ditto.ide.code.LinesText] without joining the file into one String. */
        fun overLines(
            editor: CodeEditor,
            opens: (Char) -> Boolean,
            part: (Char) -> Boolean,
            offers: (CharSequence, Int) -> Pair<Int, List<CompletionItem>>?,
        ): WordCompletion = WordCompletion(editor, opens, part, offers, asLines = true)
    }

    /** The list under the word it completes. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        val now = open ?: return
        PopupAt(layout, now.starts) {
            CompletionList(now.offers, now.chosen, editor.typedFrom(now.starts)) { accept(now.offers[it]) }
        }
    }
}
