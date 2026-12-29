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
import ditto.ide.code.LinesText
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.toml.TomlCatalog
import ditto.ide.toml.TomlSchema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Completion in TOML, working as Kotlin's and Rust's do, from [find]: in a Gradle version catalog ([catalog]) in a
 * `version.ref` string the versions' aliases, in a bundle the libraries', in a library's, plugin's or version's table
 * its keys, in a header the sections not there yet ([TomlCatalog.offers]); in a file with a JSON Schema the keys and
 * values it names ([TomlSchema.offers]). It opens as such a word is typed, or with Ctrl+Shift+Space; ↑↓ choose, Enter or Tab
 * completes, Esc closes. The word typed picks out the offers it matches (its letters in order, case ignored).
 *
 * [find] reads the text off the interface's thread, from a snapshot of its lines (no copy), and a key typed meanwhile
 * stops it: a 100 MB file types as fast with completion as without.
 */
class TomlCompletion(private val editor: CodeEditor, private val find: (CharSequence, Int) -> Found?) {
    /** What completes at an offset: the offers from where their word starts, marked in the list by [letter] in [tint]. */
    class Found(val from: Int, val offers: List<TomlSchema.Offer>, val letter: String, val tint: Color)

    /** Completion open at the caret: the offers that match, the one chosen, where the word starts, and the text and caret it is for. */
    class Open(val offers: List<TomlSchema.Offer>, val letter: String, val tint: Color, val starts: Place, val revision: Long, val caret: Place, val chosen: Int = 0, val moved: Boolean = false)

    var open by mutableStateOf<Open?>(null)
        private set

    /** The text and caret completion was last asked for, which [follow] reads offers for. */
    private class Ask(val revision: Long, val caret: Place)

    private var asked by mutableStateOf<Ask?>(null)

    /** Asks for completion of the word at the caret: it opens once read, or closes where there is nothing to offer. */
    fun offer() {
        val primary = editor.primary
        if (!primary.empty || editor.selections.size > 1) return close()
        asked = Ask(editor.revision, primary.caret)
    }

    fun close() {
        asked = null
        open = null
    }

    /** Reads what was last asked for ([offer]) off the interface's thread, a newer ask stopping it, and opens it while the text and caret are as asked. */
    private suspend fun read(ask: Ask) {
        val buffer = editor.buffer
        val lines = buffer.snapshot()
        val length = buffer.length
        val offset = buffer.offsetOf(ask.caret)
        val read = withContext(Dispatchers.Default) {
            val text = LinesText(lines, length, coroutineContext[Job])
            find(text, offset)?.let { found -> found to text.subSequence(found.from, offset).toString() }
        }
        if (editor.revision != ask.revision || editor.primary.caret != ask.caret || asked !== ask) return
        val (found, typed) = read ?: return close()
        val offers = found.offers.filter { ditto.ide.code.completionMatches(it.label, typed) && it.insert != typed }
        if (offers.isEmpty()) return close()
        // The offer a person moved to stays chosen where it is still offered; else the best is.
        val moved = open?.takeIf { it.moved }?.let { old -> offers.indexOfFirst { it.label == old.offers.getOrNull(old.chosen)?.label } }?.takeIf { it >= 0 }
        open = Open(offers, found.letter, found.tint, buffer.placeOf(found.from), ask.revision, ask.caret, moved ?: 0, moved != null)
    }

    /** Puts [offer] in place of the word, up to its end with [wholeWord]. */
    fun accept(offer: TomlSchema.Offer, wholeWord: Boolean = false) {
        val now = open ?: return
        val caret = editor.primary.caret
        val line = editor.buffer.line(caret.line)
        var to = caret.column
        // A quoted value's closing quote goes with it; a bare word (a catalog's alias) leaves its string's quote.
        val word = if (offer.insert.endsWith('"')) "_.-\"" else "_.-"
        if (wholeWord) while (to < line.length && (line[to].isLetterOrDigit() || line[to] in word)) to++
        val end = Place(caret.line, now.starts.column + offer.insert.length)
        editor.change(EditKind.COMPLETE, listOf(CodeEditor.Replacement(now.starts, Place(caret.line, to), offer.insert)), listOf(Selection(end, end)))
        close()
    }

    /** Reads what is asked for, and follows the caret while open: closes once it leaves the word, and offers again as the word changes. */
    suspend fun follow() = coroutineScope {
        launch { snapshotFlow { asked }.collectLatest { ask -> if (ask != null) read(ask) } }
        snapshotFlow { editor.revision to editor.primary }.collect { (revision, primary) ->
            val now = open ?: return@collect
            if (now.revision == revision && now.caret == primary.caret && primary.empty) return@collect
            val caret = primary.caret
            if (primary.empty && caret.line == now.starts.line && caret.column >= now.starts.column && revision != now.revision) offer() else close()
        }
    }

    /** What text typed does: opens completion on a name's character, a quote, `{`, `,` or `[`; closes it on anything else. */
    fun typed(text: String) {
        val c = text.singleOrNull()
        val opens = c != null && (c.isLetterOrDigit() || c in "_.-\"[{," || (c == ' ' && afterSign()))
        if (open != null && !opens) close() else if (opens) offer()
    }

    /** Whether the space just typed follows `=`, `,`, `{` or `[`: where a value or key starts, not in indentation or a word's gap. */
    private fun afterSign(): Boolean {
        val caret = editor.primary.caret
        val before = editor.buffer.line(caret.line).subSequence(0, caret.column).trimEnd()
        return before.isNotEmpty() && before.last() in "=,{["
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
                open = Open(now.offers, now.letter, now.tint, now.starts, now.revision, now.caret, nextChosen, moved = true)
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

    /** The list under the word it completes. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        val now = open ?: return
        val items = remember(now.offers) { now.offers.map { CompletionItem(it.label, now.letter, now.tint, it.detail) } }
        PopupAt(layout, now.starts) {
            CompletionList(items, now.chosen, editor.typedFrom(now.starts)) { accept(now.offers[it]) }
        }
    }

    companion object {
        private val KEY = Color(0xFFA3A7B3)
        private val VALUE = Color(0xFF8AB4FF)

        /** A version catalog's offers ([TomlCatalog.offers]), marked as before: versions "v", libraries "l", keys "k". */
        fun catalog(text: CharSequence, offset: Int): Found? {
            // A catalog is a few hundred lines, read whole.
            val found = TomlCatalog.offers(text.toString(), offset) ?: return null
            val (letter, tint, detail) = when (found.kind) {
                TomlCatalog.Section.VERSIONS -> Triple("v", Color(0xFF8AB4FF), "version")
                TomlCatalog.Section.LIBRARIES -> Triple("l", Color(0xFF6FD0C5), "library")
                else -> Triple("k", KEY, "")
            }
            return Found(found.from, found.words.map { TomlSchema.Offer(it, it, detail) }, letter, tint)
        }

        /** A schema's offers: keys "k", values "v". */
        fun schema(found: TomlSchema.Offers?): Found? = found?.let { Found(it.from, it.offers, if (it.keys) "k" else "v", if (it.keys) KEY else VALUE) }
    }
}
