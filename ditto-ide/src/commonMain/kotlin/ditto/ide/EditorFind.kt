package ditto.ide

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import toolkit.text.loc
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeFind
import ditto.ide.code.EditKind
import ditto.ide.code.FindQuery
import ditto.ide.code.FoundMatches
import ditto.ide.code.Place
import ditto.ide.code.Selection

/**
 * Find and replace in one editor, with the keys of IntelliJ's find bar: Ctrl+F finds, Ctrl+R replaces too, the text selected
 * on one line as what to look for; each match shows as it is typed, the next one from where the search began selected;
 * Enter and F3 go to the next, Shift with them to the one before; Alt+C, Alt+W and Alt+X turn on matching case, whole
 * words and regular expressions; Alt+R replaces the selected match, Alt+A every one, as one step to undo; Escape closes.
 */
class FindState(private val editor: CodeEditor) {
    var visible by mutableStateOf(false)
        private set
    var replacing by mutableStateOf(false)
        private set
    var query by mutableStateOf(FindQuery(""))
        private set
    var replacement by mutableStateOf("")

    /** What the last search found, of the text at [CodeEditor.revision] [searchedAt], and which match is current. */
    var found: CodeFind.Found by mutableStateOf(CodeFind.Found.NONE)
        private set
    var current by mutableIntStateOf(-1)
        private set
    private var searchedAt = -1L

    /** Where the search began: a new query selects the first match from here, as the query is typed. */
    private var from = 0

    /** Counts the times the panel was opened, so its field takes the keyboard each time. */
    var opened by mutableIntStateOf(0)
        private set

    /**
     * Whether [event] presses the keys the host's keymap gives the command [id] ([CodeEditor.FIND] and the others), for
     * the panel's fields, which are not the editor; null where the host has no keymap, and the panel's own keys hold.
     */
    var keys: ((id: String, event: KeyEvent) -> Boolean)? = null

    /** Opens the panel (with the replace field where [replace]), what is selected on one line as what to look for. */
    fun open(replace: Boolean) {
        val selection = editor.primary
        if (!selection.empty && selection.start.line == selection.end.line) query = query.copy(text = editor.selected(selection))
        from = editor.buffer.offsetOf(selection.start)
        replacing = replace
        visible = true
        opened++
    }

    /** Closes the panel; its matches go with it. */
    fun close() {
        visible = false
        editor.showFound(null)
    }

    fun change(query: FindQuery) {
        if (query == this.query) return
        this.query = query
    }

    fun toggleCase() = change(query.copy(matchCase = !query.matchCase))
    fun toggleWords() = change(query.copy(words = !query.words))
    fun toggleRegex() = change(query.copy(regex = !query.regex))

    /**
     * Searches the text as it stands for [query], off the interface's thread, and shows what it finds; where the query
     * changed, the first match from where the search began is selected.
     */
    suspend fun search(newQuery: Boolean) {
        val text = editor.text
        val revision = editor.revision
        val query = query
        val result = withContext(Dispatchers.Default) { CodeFind.search(text, query) }
        // Typed meanwhile: the next search shows what this one would have.
        if (editor.revision != revision || query != this.query || !visible) return
        found = result
        searchedAt = revision
        val selection = editor.primary
        val selected = result.indexOf(editor.buffer.offsetOf(selection.start), editor.buffer.offsetOf(selection.end))
        current = when {
            result.size == 0 -> -1
            newQuery -> result.atOrAfter(from)
            selected >= 0 -> selected
            else -> result.atOrAfter(editor.buffer.offsetOf(selection.start))
        }
        if (newQuery && current >= 0) select(current) else show()
    }

    private fun show() = editor.showFound(FoundMatches(found.starts, found.ends, current, searchedAt))

    private fun select(index: Int) {
        current = index
        editor.selectOne(editor.buffer.placeOf(found.starts[index]), editor.buffer.placeOf(found.ends[index]))
        editor.reveal()
        show()
    }

    /** Whether what is found is of the text as it stands. */
    private val fresh: Boolean get() = searchedAt == editor.revision

    /** The next match after the selection (the first, after the last), or the one before it. */
    fun step(forward: Boolean) {
        if (!fresh || found.size == 0) return
        val selection = editor.primary
        val start = editor.buffer.offsetOf(selection.start)
        val end = editor.buffer.offsetOf(selection.end)
        val on = found.indexOf(start, end)
        val next = when {
            on >= 0 -> (on + if (forward) 1 else -1).mod(found.size)
            forward -> found.atOrAfter(end)
            else -> found.before(start)
        }
        select(next)
    }

    /**
     * Replaces the selected match and selects the next (IntelliJ's Replace): where no match is selected, it selects the
     * next one first, to replace at the next press.
     */
    fun replaceOne() {
        if (!fresh || found.size == 0 || editor.readOnly) return
        val selection = editor.primary
        val start = editor.buffer.offsetOf(selection.start)
        val on = found.indexOf(start, editor.buffer.offsetOf(selection.end))
        if (on < 0) {
            step(forward = true)
            return
        }
        val text = editor.text
        val put = CodeFind.replacement(text, query, found.starts[on], found.ends[on], replacement)
        val at = editor.buffer.placeOf(found.starts[on])
        val after = editor.buffer.placeOf(found.ends[on])
        editor.change(EditKind.REPLACE, listOf(CodeEditor.Replacement(at, after, put)), listOf(Selection(at)))
        // The search goes on from just past what was put.
        from = start + put.length
        val again = CodeFind.search(editor.text, query)
        found = again
        searchedAt = editor.revision
        if (again.size == 0) {
            current = -1
            show()
        } else {
            select(again.atOrAfter(from))
        }
    }

    /** Replaces every match, as one step to undo; the carets stay where they were among the text. */
    fun replaceAll() {
        if (!fresh || found.size == 0 || editor.readOnly) return
        val text = editor.text
        val replacements = (0 until found.size).map { i ->
            CodeEditor.Replacement(editor.buffer.placeOf(found.starts[i]), editor.buffer.placeOf(found.ends[i]), CodeFind.replacement(text, query, found.starts[i], found.ends[i], replacement))
        }
        val caret = editor.buffer.offsetOf(editor.primary.caret)
        // The caret moves with the text replaced before it.
        var shift = 0
        for (i in 0 until found.size) {
            if (found.ends[i] > caret) break
            shift += replacements[i].text.length - (found.ends[i] - found.starts[i])
        }
        val count = found.size
        val newCaret = caret + shift
        editor.change(EditKind.REPLACE, replacements, listOf(Selection(Place.START)), title = "Replace all ({count})".loc("count" to count))
        editor.selectOne(editor.buffer.placeOf(newCaret.coerceIn(0, editor.buffer.offsetOf(editor.buffer.end))))
        found = CodeFind.search(editor.text, query)
        searchedAt = editor.revision
        current = -1
        show()
    }

    /**
     * The panel's keys while the editor has the keyboard: Ctrl+F and Ctrl+R open it, F3 and Shift+F3 step through the
     * matches, Escape closes it.
     */
    fun editorKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        // A host's keymap answers these where it has them ([CodeEditor.keymapCommands]): the keys are the person's.
        if (CodeEditor.FIND in editor.keymapCommands) return false
        val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
        return when {
            control && !event.isShiftPressed && event.key == Key.F -> {
                open(replace = false)
                true
            }
            control && !event.isShiftPressed && event.key == Key.R -> {
                open(replace = true)
                true
            }
            visible && !control && event.key == Key.F3 -> {
                step(forward = !event.isShiftPressed)
                true
            }
            else -> false
        }
    }

    /**
     * Escape in the editor while the panel shows, with one caret: closes it, before the editor's own Escape (which
     * would only put the found match's selection away), as IntelliJ's.
     */
    fun escapeKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || event.key != Key.Escape || !visible || editor.selections.size != 1) return false
        close()
        return true
    }

    /** The panel's keys in its fields; [backToEditor] gives the editor the keyboard again. */
    internal fun fieldKey(event: KeyEvent, backToEditor: () -> Unit): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val alt = event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed
        val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
        val bound = keys?.takeIf { CodeEditor.FIND in editor.keymapCommands }
        if (bound != null) {
            when {
                bound(CodeEditor.FIND_NEXT, event) -> step(forward = true)
                bound(CodeEditor.FIND_PREVIOUS, event) -> step(forward = false)
                bound(CodeEditor.REPLACE, event) -> {
                    replacing = true
                    opened++
                }
                bound(CodeEditor.FIND, event) -> {
                    replacing = false
                    opened++
                }
                else -> null
            }?.let { return true }
        }
        when {
            event.key == Key.Escape -> {
                close()
                backToEditor()
            }
            (event.key == Key.Enter || event.key == Key.NumPadEnter) && !alt && !control -> step(forward = !event.isShiftPressed)
            bound == null && event.key == Key.F3 -> step(forward = !event.isShiftPressed)
            alt && event.key == Key.C -> toggleCase()
            alt && event.key == Key.W -> toggleWords()
            alt && event.key == Key.X -> toggleRegex()
            alt && event.key == Key.R && replacing -> replaceOne()
            alt && event.key == Key.A && replacing -> replaceAll()
            bound == null && control && event.key == Key.R && !event.isShiftPressed -> {
                replacing = true
                opened++
            }
            bound == null && control && event.key == Key.F && !event.isShiftPressed -> {
                replacing = false
                opened++
            }
            else -> return false
        }
        return true
    }
}

/**
 * Find and replace over an editor while [state] shows it, floating at the right of its code ([FindPanel]): it goes in the
 * box the code fills, after it, and moves none of it. [backToEditor] gives the editor the keyboard again.
 */
@Composable
fun BoxScope.EditorFindPanel(state: FindState, editor: CodeEditor, backToEditor: () -> Unit) {
    if (!state.visible) return
    // Searched again as the query or the text changes; a new query moves the selection to its first match.
    LaunchedEffect(state) {
        var last: FindQuery? = null
        snapshotFlow { state.query to editor.revision }.collect { (query, _) ->
            state.search(newQuery = query != last)
            last = query
        }
    }
    val found = state.found
    val count = when {
        state.query.text.isEmpty() -> ""
        found.size == 0 -> "0 results"
        state.current >= 0 -> "${state.current + 1}/${found.size}${if (found.more) "+" else ""}"
        else -> "${found.size}${if (found.more) "+" else ""} results"
    }
    FindPanel(
        state.query, state::change, "Search".loc, state.opened, FindCount(count, none = found.size == 0, wrong = found.error),
        onStep = state::step,
        onClose = {
            state.close()
            backToEditor()
        },
        onKey = { state.fieldKey(it, backToEditor) },
        modifier = Modifier.align(Alignment.TopEnd).padding(ACTION_PANEL_MARGIN).widthIn(max = ACTION_PANEL_WIDTH).fillMaxWidth(),
        replacement = if (state.replacing) state.replacement else null, onReplacement = { state.replacement = it },
        canReplace = !editor.readOnly && found.size > 0, onReplace = state::replaceOne, onReplaceAll = state::replaceAll,
    )
}
