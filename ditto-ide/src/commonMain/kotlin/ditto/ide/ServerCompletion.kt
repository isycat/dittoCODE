package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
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
import ditto.ide.code.TextChange
import ditto.ide.lsp.LanguageServerClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Completion from a document's language server, working as Kotlin's does ([KotlinCompletion]): it opens as a name is
 * typed (two characters), after `.` or `::`, or with Ctrl+Shift+Space; ↑↓ and Page Up/Down choose, Enter completes (Tab
 * replaces the rest of the word too), Esc closes. The server offers everything that fits the place; the word typed
 * picks out those it matches (its letters in order, case ignored), in the server's own order, as VS Code filters them.
 * A function's parentheses go in with it, the caret between them where it takes arguments.
 */
class ServerCompletion(private val editor: CodeEditor, private val document: CodeDocument, private val scope: CoroutineScope, private val server: () -> LanguageServerClient?) {
    /** Completion open at the caret: the offers that match the word, the one chosen (by the person, where they [moved] to it), where the word starts, and the text and caret it is for. */
    class Open(val offers: List<ditto.ide.lsp.Completion>, val starts: Place, val revision: Long, val caret: Place, val chosen: Int = 0, val asked: Boolean = false, val moved: Boolean = false)

    var open by mutableStateOf<Open?>(null)
        private set

    private var asking: Job? = null
    private val awaited = OffersAwaited()

    /** Opens completion for the word the caret ends, or closes it where there is nothing to offer; [asked] by Ctrl+Shift+Space. */
    fun offer(asked: Boolean): Job? {
        val primary = editor.primary
        val caret = primary.caret
        val line = editor.buffer.line(caret.line)
        var start = caret.column
        while (start > 0 && (line[start - 1].isLetterOrDigit() || line[start - 1] == '_')) start--
        val afterDot = start > 0 && line[start - 1] == '.' && !(start > 1 && line[start - 2] == '.')
        val afterPath = start > 1 && line[start - 1] == ':' && line[start - 2] == ':'
        if (!primary.empty || editor.selections.size > 1 || !asked && !afterDot && !afterPath && caret.column - start < 2) {
            close()
            return null
        }
        val revision = editor.revision
        val typed = line.substring(start, caret.column)
        asking?.cancel()
        val starts = Place(caret.line, start)
        // The offers for the word before a dot are none for the word after it: Enter would put one there.
        if (open?.starts != starts) open = null
        return scope.launch {
            val server = server() ?: return@launch
            awaited.during(starts) {
                // While it still reads the project it may have nothing to offer: asked again once it has read it.
                val loaded = server.loaded.value
                var offers = server.completion(document.file, caret).filter { matches(it.label, typed) }
                if (offers.isEmpty() && !loaded) {
                    server.loaded.first { it }
                    if (editor.revision != revision || editor.primary.caret != caret) return@during
                    offers = server.completion(document.file, caret).filter { matches(it.label, typed) }
                }
                if (editor.revision != revision || editor.primary.caret != caret) return@during
                val moved = open?.takeIf { it.moved }?.let { old -> offers.indexOfFirst { it.label == old.offers.getOrNull(old.chosen)?.label } }?.takeIf { it >= 0 }
                open = if (offers.isEmpty()) null else Open(offers, starts, revision, caret, moved ?: 0, asked, moved != null)
            }
        }.also { asking = it }
    }

    fun close() {
        asking?.cancel()
        open = null
    }

    /**
     * Puts [offer] in place of the typed part of the word, or of the whole word with [wholeWord], once the server has
     * said what else it brings (an import); nothing where the text changed meanwhile.
     */
    fun accept(offer: ditto.ide.lsp.Completion, wholeWord: Boolean = false): Job? {
        val now = open ?: return null
        val server = server()
        if (offer.item?.get("data") == null || offer.extraEdits.isNotEmpty() || server == null) {
            put(now, offer, wholeWord)
            return null
        }
        val revision = editor.revision
        asking?.cancel()
        return scope.launch {
            val resolved = server.resolve(offer)
            if (editor.revision == revision && open === now) put(now, resolved, wholeWord)
        }.also { asking = it }
    }

    private fun put(now: Open, offer: ditto.ide.lsp.Completion, wholeWord: Boolean) {
        val caret = editor.primary.caret
        val from = minOf(now.starts, offer.from?.takeIf { it.line == caret.line } ?: now.starts)
        val line = editor.buffer.line(caret.line)
        var to = caret.column
        if (wholeWord) while (to < line.length && (line[to].isLetterOrDigit() || line[to] == '_')) to++
        val insert = offer.insert
        // The parentheses come with the server's snippet; where they follow already, only the name goes in.
        val named = if (line.getOrNull(to) == '(' && insert.endsWith(")") && '(' in insert) insert.substringBefore('(') else insert
        val caretAt = minOf(offer.caret, named.length)
        val selected = minOf(offer.caretEnd, named.length)
        val end = Place(caret.line, to)
        // With it, the edits the server adds elsewhere (an import), in the same undo step, as VS Code makes them.
        val extra = offer.extraEdits.filter { it.to <= from || it.from >= end }
        var anchor = placeIn(from, named, caretAt)
        var head = placeIn(from, named, selected)
        for (edit in extra.filter { it.to <= from }.sortedByDescending { it.from }) {
            val change = TextChange(edit.from, editor.buffer.text(edit.from, edit.to), edit.text)
            anchor = change.map(anchor, after = true)
            head = change.map(head, after = true)
        }
        editor.change(EditKind.COMPLETE, listOf(CodeEditor.Replacement(from, end, named)) + extra.map { CodeEditor.Replacement(it.from, it.to, it.text) },
            listOf(Selection(anchor, head)))
        close()
    }

    /** Where [offset] into [text] lands once [text] is put in at [from]. */
    private fun placeIn(from: Place, text: String, offset: Int): Place {
        val before = text.substring(0, offset)
        val breaks = before.count { it == '\n' }
        return if (breaks == 0) Place(from.line, from.column + offset) else Place(from.line + breaks, offset - before.lastIndexOf('\n') - 1)
    }

    /** Follows the caret while open: closes once it leaves the word, and offers again as the word changes. */
    suspend fun follow() {
        snapshotFlow { editor.revision to editor.primary }.collect { (revision, primary) ->
            val now = open ?: return@collect
            if (now.revision == revision && now.caret == primary.caret && primary.empty) return@collect
            val caret = primary.caret
            if (primary.empty && editor.selections.size == 1 && caret.line == now.starts.line && caret.column >= now.starts.column && revision != now.revision) {
                val shrankToStart = caret.column == now.starts.column && now.caret.column > now.starts.column
                if (shrankToStart) offer(asked = false) else offer(asked = now.asked)
            } else close()
        }
    }

    /** What text typed does: opens completion on a name's second character, a dot or `::`; closes it on anything else. */
    fun typed(text: String) {
        val c = text.singleOrNull()
        when {
            open != null -> if (c == null || !(c.isLetterOrDigit() || c == '_' || c == '.' || c == ':')) close()
            c != null && (c.isLetterOrDigit() || c == '_' || c == '.' || c == ':') -> offer(asked = false)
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
                open = Open(now.offers, now.starts, now.revision, now.caret, nextChosen, now.asked, moved = true)
                return true
            }
            when (event.key) {
                Key.Enter, Key.NumPadEnter -> {
                    accept(now.offers[now.chosen])
                    return true
                }
                Key.Tab -> {
                    accept(now.offers[now.chosen], wholeWord = true)
                    return true
                }
                Key.Escape -> {
                    close()
                    return true
                }
                Key.DirectionLeft, Key.DirectionRight, Key.MoveHome, Key.MoveEnd -> close()
            }
        }
        if (control && event.isShiftPressed && event.key == Key.Spacebar && CodeEditor.COMPLETE !in editor.keymapCommands) {
            offer(asked = true)
            return true
        }
        return false
    }

    /** The list under the word it completes. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        val now = open
        val items = remember(now?.offers) { now?.offers.orEmpty().map { offer -> mark(offer.kind).let { (letter, tint) -> CompletionItem(offer.label, letter, tint, offer.detail) } } }
        CompletionPopup(layout, now?.starts ?: awaited.starts ?: return, now?.let {
            {
                CompletionList(items, now.chosen, editor.typedFrom(now.starts)) { accept(now.offers[it]) }
            }
        })
    }

    companion object {
        /** Whether [label] has the letters of [typed] in order, case ignored, as VS Code's completion filter reads them. */
        fun matches(label: String, typed: String): Boolean = ditto.ide.code.completionMatches(label, typed)

        /** A kind's letter and colour, as Kotlin's list marks them (the protocol's CompletionItemKind). */
        fun mark(kind: Int): Pair<String, Color> = when (kind) {
            7, 22 -> "S" to Color(0xFF6FD0C5) // class, struct
            8 -> "T" to Color(0xFF6FD0C5) // interface: a trait
            13 -> "E" to Color(0xFF6FD0C5) // enum
            25 -> "T" to Color(0xFF6FD0C5) // type parameter
            2, 3, 4 -> "f" to Color(0xFFC59BFF) // method, function, constructor
            5, 10 -> "p" to Color(0xFFE8C46A) // field, property
            20 -> "e" to Color(0xFFF2B07A) // enum member
            6 -> "v" to Color(0xFF8AB4FF) // variable
            21 -> "c" to Color(0xFFE8C46A) // constant
            9 -> "m" to Color(0xFF6FD0C5) // module
            14 -> "k" to Color(0xFFA3A7B3) // keyword
            15 -> "s" to Color(0xFFA3A7B3) // snippet
            else -> "·" to Color(0xFFA3A7B3)
        }
    }
}
