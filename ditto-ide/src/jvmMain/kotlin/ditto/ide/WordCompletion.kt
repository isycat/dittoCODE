package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.IntOffset
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import toolkit.ui.EditorPopup

/**
 * Completion of the word at the caret, working as Kotlin's and Rust's do, for a language whose names its own reading
 * finds: Slang's ([SlangCompletions]), YAML's aliases ([ditto.ide.yaml.YamlAnchors]). [offers] gives, for the text and
 * the caret's offset, where the word starts and what completes it; [opens] the characters that, typed, open it; [part]
 * those a word holds. ↑↓ choose, Enter or Tab completes, Esc closes, Ctrl+Space opens.
 */
class WordCompletion(
    private val editor: CodeEditor,
    private val opens: (Char) -> Boolean,
    private val part: (Char) -> Boolean,
    private val offers: (String, Int) -> Pair<Int, List<CompletionItem>>?,
) {
    /** Completion open at the caret: the offers, the one chosen, where the word starts, and the text and caret it is for. */
    class Open(val offers: List<CompletionItem>, val starts: Place, val revision: Long, val caret: Place, val chosen: Int = 0)

    var open by mutableStateOf<Open?>(null)
        private set

    /** Opens completion for the word at the caret, or closes it where there is nothing to offer. */
    fun offer() {
        val primary = editor.primary
        if (!primary.empty || editor.selections.size > 1) return close()
        val caret = primary.caret
        val text = editor.text
        val offset = editor.buffer.offsetOf(caret)
        val (start, found) = offers(text, offset) ?: return close()
        val typed = text.substring(start, offset)
        val matching = found.filter { it.text != typed && ditto.ide.code.completionMatches(it.text, typed) }
        if (matching.isEmpty()) return close()
        val chosen = open?.let { old -> matching.indexOfFirst { it.text == old.offers.getOrNull(old.chosen)?.text } }?.takeIf { it >= 0 } ?: 0
        open = Open(matching, editor.buffer.placeOf(start), editor.revision, caret, chosen)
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

    /** The keys completion takes: choosing, completing and closing while open; Ctrl+Space to open. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
        val now = open
        if (now != null) {
            val step = when (event.key) {
                Key.DirectionDown -> 1
                Key.DirectionUp -> -1
                Key.PageDown -> COMPLETION_ROWS
                Key.PageUp -> -COMPLETION_ROWS
                else -> 0
            }
            if (step != 0) {
                open = Open(now.offers, now.starts, now.revision, now.caret, (now.chosen + step).coerceIn(0, now.offers.lastIndex))
                return true
            }
            when (event.key) {
                Key.Enter, Key.NumPadEnter -> { accept(now.offers[now.chosen]); return true }
                Key.Tab -> { accept(now.offers[now.chosen], wholeWord = true); return true }
                Key.Escape -> { close(); return true }
                Key.DirectionLeft, Key.DirectionRight, Key.MoveHome, Key.MoveEnd -> close()
            }
        }
        if (control && event.key == Key.Spacebar && CodeEditor.COMPLETE !in editor.keymapCommands) {
            offer()
            return true
        }
        return false
    }

    /** The list under the word it completes. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        val now = open ?: return
        val under = layout.caretRect(now.starts)
        EditorPopup(offset = IntOffset(under.left.toInt(), (under.bottom + 2).toInt())) {
            CompletionList(now.offers, now.chosen) { accept(now.offers[it]) }
        }
    }

    companion object {
        /**
         * Slang's completion: its names, its modules', and after a dot the members of what is before it; none in a
         * comment or a string ([quiet]).
         */
        fun slang(editor: CodeEditor, quiet: (String, Int) -> Boolean, symbols: () -> List<SlangSymbol>): WordCompletion = WordCompletion(
            editor, opens = { SlangSyntax.isIdentifierStart(it) || it == '.' }, part = SlangSyntax::isIdentifierPart,
        ) { text, offset ->
            // Already ordered and matched by what was typed, as Slang's own completion has them.
            if (quiet(text, offset)) null
            else SlangCompletions.typed(text, offset).first to SlangCompletions.at(text, offset, symbols()).map { CompletionItem(it.text, mark(it.kind), tint(it.kind), it.detail) }
        }

        /** YAML's: after `*`, the anchors before it in its document. */
        fun yamlAliases(editor: CodeEditor): WordCompletion = WordCompletion(
            editor, opens = { it == '*' }, part = ditto.ide.yaml.YamlAnchors::isNamePart,
        ) { text, offset ->
            ditto.ide.yaml.YamlAnchors.offers(text, offset)?.let { (start, names) -> start to names.map { CompletionItem(it, "a", ANCHOR, "anchor") } }
        }

        private val ANCHOR = Color(0xFF8AB4FF)

        private fun mark(kind: SlangSymbolKind?): String = when (kind) {
            SlangSymbolKind.TYPE -> "t"
            SlangSymbolKind.FUNCTION -> "f"
            SlangSymbolKind.FIELD -> "p"
            SlangSymbolKind.VARIABLE -> "v"
            SlangSymbolKind.CONSTANT -> "c"
            null -> "k"
        }

        private fun tint(kind: SlangSymbolKind?): Color = when (kind) {
            SlangSymbolKind.TYPE -> Color(0xFF6FD0C5)
            SlangSymbolKind.FUNCTION -> Color(0xFFE5B567)
            SlangSymbolKind.FIELD, SlangSymbolKind.VARIABLE -> Color(0xFF8AB4FF)
            SlangSymbolKind.CONSTANT -> Color(0xFFC792EA)
            null -> Color(0xFFA3A7B3)
        }
    }
}
