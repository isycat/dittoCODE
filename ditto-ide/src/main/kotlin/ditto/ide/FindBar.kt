package ditto.ide

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.loadSvgPainter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import toolkit.text.loc
import toolkit.ui.Button
import toolkit.ui.Label
import toolkit.ui.TextInput
import toolkit.ui.Theme
import toolkit.ui.Tip
import toolkit.ui.rememberHover
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeFind
import ditto.ide.code.EditKind
import ditto.ide.code.FindQuery
import ditto.ide.code.FoundMatches
import ditto.ide.code.Place
import ditto.ide.code.Selection

/**
 * Find and replace in one editor, as IntelliJ's find bar works: Ctrl+F finds, Ctrl+R replaces too, the text selected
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

    val searchFocus = FocusRequester()
    val replaceFocus = FocusRequester()

    /** Counts the times the bar was opened, so its field takes the keyboard each time. */
    var opened by mutableIntStateOf(0)
        private set

    /**
     * Whether [event] presses the keys the host's keymap gives the command [id] ([CodeEditor.FIND] and the others), for
     * the bar's fields, which are not the editor; null where the host has no keymap, and the bar's own keys hold.
     */
    var keys: ((id: String, event: KeyEvent) -> Boolean)? = null

    /** Opens the bar (with the replace field where [replace]), what is selected on one line as what to look for. */
    fun open(replace: Boolean) {
        val selection = editor.primary
        if (!selection.empty && selection.start.line == selection.end.line) query = query.copy(text = editor.selected(selection))
        from = editor.buffer.offsetOf(selection.start)
        replacing = replace
        visible = true
        opened++
    }

    /** Closes the bar; its matches go with it. */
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
            on >= 0 -> Math.floorMod(on + if (forward) 1 else -1, found.size)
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
     * The bar's keys while the editor has the keyboard: Ctrl+F and Ctrl+R open it, F3 and Shift+F3 step through the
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
     * Escape in the editor while the bar shows, with one caret: closes the bar, before the editor's own Escape (which
     * would only put the found match's selection away), as IntelliJ's.
     */
    fun escapeKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || event.key != Key.Escape || !visible || editor.selections.size != 1) return false
        close()
        return true
    }

    /** The bar's keys in its fields; [backToEditor] gives the editor the keyboard again. */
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
 * The find bar over an editor while [state] shows it: what to look for, with its case, words and regular expression
 * toggles, how many matches and which, the steps between them; and while replacing, what to put and the two replaces.
 * [backToEditor] gives the editor the keyboard again.
 */
@Composable
fun FindBar(state: FindState, editor: CodeEditor, backToEditor: () -> Unit) {
    if (!state.visible) return
    // Searched again as the query or the text changes; a new query moves the selection to its first match.
    LaunchedEffect(state) {
        var last: FindQuery? = null
        snapshotFlow { state.query to editor.revision }.collect { (query, _) ->
            state.search(newQuery = query != last)
            last = query
        }
    }
    // Each Ctrl+F or Ctrl+R gives the search field the keyboard, its text selected to type over, as IntelliJ's does.
    LaunchedEffect(state.opened) { state.searchFocus.requestFocus() }
    val colors = Theme.colors
    val icons = findIcons()
    val keys = Modifier.onPreviewKeyEvent { state.fieldKey(it, backToEditor) }
    Column(Modifier.fillMaxWidth().background(colors.header).padding(horizontal = 8.dp, vertical = 4.dp).then(keys)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(360.dp)) {
                TextInput(
                    state.query.text, { state.change(state.query.copy(text = it)) }, placeholder = "Search".loc, live = true,
                    focusRequester = state.searchFocus, selection = androidx.compose.ui.text.TextRange(0, state.query.text.length),
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) { FindToggles(state.query, state::change) }
                    },
                )
            }
            Spacer(Modifier.width(10.dp))
            val found = state.found
            val count = when {
                found.error != null -> "Bad regex"
                state.query.text.isEmpty() -> ""
                found.size == 0 -> "0 results"
                state.current >= 0 -> "${state.current + 1}/${found.size}${if (found.more) "+" else ""}"
                else -> "${found.size}${if (found.more) "+" else ""} results"
            }
            Label(count, style = Theme.type.small, color = if (found.error != null || (found.size == 0 && state.query.text.isNotEmpty())) colors.error else colors.textSecondary, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            IconAction(icons.up, "Previous occurrence (Shift+Enter)".loc) { state.step(forward = false) }
            IconAction(icons.down, "Next occurrence (Enter)".loc) { state.step(forward = true) }
            Spacer(Modifier.weight(1f))
            IconAction(icons.close, "Close (Escape)".loc) {
                state.close()
                backToEditor()
            }
        }
        state.found.error?.let { error -> Label(error, style = Theme.type.small, color = colors.error, maxLines = 2) }
        if (state.replacing) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(360.dp)) {
                    TextInput(state.replacement, { state.replacement = it }, placeholder = "Replace".loc, live = true, focusRequester = state.replaceFocus)
                }
                Spacer(Modifier.width(10.dp))
                Tip("Replace the selected match and go to the next (Alt+R)".loc) {
                    Button("Replace".loc, enabled = !editor.readOnly && state.found.size > 0) { state.replaceOne() }
                }
                Spacer(Modifier.width(6.dp))
                Tip("Replace every match, as one step to undo (Alt+A)".loc) {
                    Button("Replace All".loc, enabled = !editor.readOnly && state.found.size > 0) { state.replaceAll() }
                }
            }
        }
    }
}

internal class FindIcons(val matchCase: Painter, val words: Painter, val regex: Painter, val up: Painter, val down: Painter, val close: Painter)

/** IntelliJ's find bar icons, its dark ones on a dark interface. */
@Composable
internal fun findIcons(): FindIcons {
    val dark = Theme.colors.header.luminance() < 0.5f
    val density = LocalDensity.current
    return remember(dark, density) {
        fun load(name: String) = FindState::class.java.getResourceAsStream("/ditto/ide/icons/find/$name${if (dark) "_dark" else ""}.svg")!!.use { loadSvgPainter(it, density) }
        FindIcons(load("matchCase"), load("exactWords"), load("regex"), load("up"), load("down"), load("close"))
    }
}

/** The search field's case, words and regular expression toggles, as IntelliJ's. */
@Composable
internal fun FindToggles(query: FindQuery, onChange: (FindQuery) -> Unit) {
    val icons = findIcons()
    Toggle(icons.matchCase, "Match case (Alt+C)".loc, query.matchCase) { onChange(query.copy(matchCase = !query.matchCase)) }
    Toggle(icons.words, "Words (Alt+W)".loc, query.words) { onChange(query.copy(words = !query.words)) }
    Toggle(icons.regex, "Regex (Alt+X)".loc, query.regex) { onChange(query.copy(regex = !query.regex)) }
}

/** A toggle in the search field, lit while on, as IntelliJ's are. */
@Composable
private fun Toggle(icon: Painter, tip: String, on: Boolean, onClick: () -> Unit) {
    val colors = Theme.colors
    val hover = rememberHover()
    Tip(tip) {
        Box(
            Modifier.size(22.dp).clip(RoundedCornerShape(4.dp))
                .background(if (on) colors.accent.copy(alpha = 0.25f) else if (hover.hovered) colors.hover else Color.Transparent)
                .then(if (on) Modifier.border(1.dp, colors.accent, RoundedCornerShape(4.dp)) else Modifier)
                .hoverable(hover.source).clickable(hover.source, indication = null, onClick = onClick)
                .semantics { contentDescription = tip },
            contentAlignment = Alignment.Center,
        ) { Image(icon, null, Modifier.size(16.dp)) }
    }
}

@Composable
internal fun IconAction(icon: Painter, tip: String, onClick: () -> Unit) {
    val colors = Theme.colors
    val hover = rememberHover()
    Tip(tip) {
        Box(
            Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).background(if (hover.hovered) colors.hover else Color.Transparent)
                .hoverable(hover.source).clickable(hover.source, indication = null, onClick = onClick)
                .semantics { contentDescription = tip },
            contentAlignment = Alignment.Center,
        ) { Image(icon, null, Modifier.size(16.dp)) }
    }
}
