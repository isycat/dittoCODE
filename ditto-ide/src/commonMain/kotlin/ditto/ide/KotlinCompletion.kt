package ditto.ide

import ditto.ide.code.kotlin.KotlinOffer
import ditto.ide.code.kotlin.KotlinSymbolKind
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinAnalyses

/**
 * Completion in a Kotlin document, as in the shader editor: it opens as a name is typed (two characters) or after a
 * dot, or with Ctrl+Shift+Space; ↑↓ and Page Up/Down choose, Enter completes (Tab replaces the rest of the word too), Esc
 * closes; it follows the caret while
 * the word is typed and closes once the caret leaves it. Offers are worked out off the interface's thread
 * ([KotlinAnalyses.complete]) and shown only if the text and caret are still as they were asked for.
 */
class KotlinCompletion(private val analyses: KotlinAnalyses, private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope) {
    /** Completion open at the caret: its offers, the one chosen (by the person, where they [moved] to it), where the word starts, and the text and caret it is for. */
    class Open(val offers: List<KotlinOffer>, val starts: Place, val revision: Long, val caret: Place, val chosen: Int = 0, val asked: Boolean = false, val moved: Boolean = false)

    var open by mutableStateOf<Open?>(null)
        private set

    private var asking: Job? = null
    private val awaited = OffersAwaited()

    /**
     * Opens completion for the word the caret ends, or closes it where there is nothing to offer; [asked] by Ctrl+Shift+Space.
     * Returns the work of finding the offers, done once they are shown or the text has moved on; null where nothing is
     * looked for.
     */
    fun offer(asked: Boolean): Job? {
        val primary = editor.primary
        val text = editor.text
        val offset = editor.buffer.offsetOf(primary.caret)
        var start = offset
        while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '_')) start--
        // A dot of a range (`..`) is not a member's.
        val afterDot = start > 0 && text[start - 1] == '.' && !(start > 1 && text[start - 2] == '.')
        val afterRange = start > 1 && text[start - 1] == '.' && text[start - 2] == '.'
        if (!primary.empty || editor.selections.size > 1 || afterRange && offset == start || !asked && !afterDot && offset - start < 2) {
            close()
            return null
        }
        val revision = editor.revision
        val caret = primary.caret
        val starts = editor.buffer.placeOf(start)
        asking?.cancel()
        // The offers for the word before a dot are none for the word after it: Enter would put one there.
        if (open?.starts != starts) open = null
        return scope.launch {
            awaited.during(starts) {
                val offers = try {
                    analyses.complete(document.file.text, text, start, offset, documents.sourceDirectory?.text, documents.openKotlinTexts())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    // Said where the person sees what went wrong, as colouring says its failures; nothing is offered.
                    documents.log.error("Kotlin completion in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                    emptyList()
                }
                if (editor.revision != revision || editor.primary.caret != caret) return@during
                // The offer a person moved to stays chosen where it is still offered; else the best is.
                val moved = open?.takeIf { it.moved }?.let { old -> offers.indexOfFirst { it.text == old.offers.getOrNull(old.chosen)?.text } }?.takeIf { it >= 0 }
                open = if (offers.isEmpty()) null else Open(offers, starts, revision, caret, moved ?: 0, asked, moved != null)
            }
        }.also { asking = it }
    }

    fun close() {
        asking?.cancel()
        open = null
    }

    /**
     * Puts [offer] in place of the typed part of the word, or of the whole word with [wholeWord] (Tab, as IntelliJ's
     * Tab replaces); a call's parentheses only where none follow, and not in an import or after `::`.
     */
    fun accept(offer: KotlinOffer, wholeWord: Boolean = false) {
        val now = open ?: return
        val caret = editor.primary.caret
        val from = minOf(now.starts, caret)
        val line = editor.buffer.line(caret.line)
        var to = caret.column
        if (wholeWord) while (to < line.length && (line[to].isLetterOrDigit() || line[to] == '_')) to++
        val next = line.getOrNull(to)
        val bare = next == '(' || line.trimStart().startsWith("import ") || line.substring(0, from.column).trimEnd().endsWith("::")
        val (insert, caretAt) = if (bare) offer.text to offer.text.length else offer.insert to offer.caretAt
        // Its import goes in with it, as one step, before the word, which moves down by the lines that takes.
        val imports = offer.imports.map { CodeEditor.Replacement(editor.buffer.placeOf(it.start), editor.buffer.placeOf(it.end), it.text) }
        val lines = imports.sumOf { edit -> edit.text.count { it == '\n' } }
        editor.change(EditKind.COMPLETE, imports + CodeEditor.Replacement(from, Place(caret.line, to), insert), listOf(Selection(Place(from.line + lines, from.column + caretAt))))
        close()
    }

    /** Follows the caret while open: closes once it leaves the word, and offers again as the word changes. */
    suspend fun follow() {
        snapshotFlow { editor.revision to editor.primary }.collect { (revision, primary) ->
            val now = open ?: return@collect
            if (now.revision == revision && now.caret == primary.caret && primary.empty) return@collect
            val caret = primary.caret
            // The list stays while the word is typed, until offers for it come; it closes once the caret leaves the word.
            if (primary.empty && editor.selections.size == 1 && caret.line == now.starts.line && caret.column >= now.starts.column && revision != now.revision) {
                val shrankToStart = caret.column == now.starts.column && now.caret.column > now.starts.column
                if (shrankToStart) offer(asked = false) else offer(asked = now.asked)
            } else close()
        }
    }

    /** What text typed does: opens completion on a name's second character or a dot; closes it on anything else. */
    fun typed(text: String) {
        val c = text.singleOrNull()
        when {
            open != null -> if (c == null || !(c.isLetterOrDigit() || c == '_' || c == '.')) close()
            c != null && (c.isLetterOrDigit() || c == '_' || c == '.') -> offer(asked = false)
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
        val items = remember(now?.offers) { now?.offers.orEmpty().map { offer -> mark(offer.kind).let { (letter, tint) -> CompletionItem(offer.text, letter, tint, offer.detail) } } }
        CompletionPopup(layout, now?.starts ?: awaited.starts ?: return, now?.let {
            {
                CompletionList(items, now.chosen, editor.typedFrom(now.starts)) { accept(now.offers[it]) }
            }
        })
    }

    internal companion object {
        /** A kind's letter and colour, as the completion list and Go to Symbol mark them. */
        fun mark(kind: KotlinSymbolKind): Pair<String, Color> = when (kind) {
            KotlinSymbolKind.CLASS -> "C" to Color(0xFF6FD0C5)
            KotlinSymbolKind.INTERFACE -> "I" to Color(0xFF6FD0C5)
            KotlinSymbolKind.OBJECT -> "O" to Color(0xFF6FD0C5)
            KotlinSymbolKind.ENUM -> "E" to Color(0xFF6FD0C5)
            KotlinSymbolKind.TYPE_ALIAS -> "T" to Color(0xFF6FD0C5)
            KotlinSymbolKind.FUNCTION -> "f" to Color(0xFFC59BFF)
            KotlinSymbolKind.PROPERTY -> "p" to Color(0xFFE8C46A)
            KotlinSymbolKind.ENUM_ENTRY -> "e" to Color(0xFFF2B07A)
            KotlinSymbolKind.LOCAL -> "v" to Color(0xFF8AB4FF)
            KotlinSymbolKind.PARAMETER -> "v" to Color(0xFF8AB4FF)
            KotlinSymbolKind.KEYWORD -> "k" to Color(0xFFA3A7B3)
        }
    }
}
