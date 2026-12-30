package ditto.ide

import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.PropertyRow
import toolkit.files.FilePath
import toolkit.files.shown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import toolkit.text.loc
import ditto.ide.code.CodeEditor
import ditto.ide.code.FindQuery
import ditto.ide.code.ProjectFind

/**
 * Find in files for a project, as IntelliJ's (Ctrl+Shift+F): what to look for, with case, words and regular expression
 * (Alt+C, Alt+W, Alt+X) and a file mask; every match of every text file as typed, its line and file listed; the chosen
 * one shown in its file below; Up and Down choose, Enter opens it there, Escape closes.
 */
class ProjectFindState(
    private val directory: () -> FilePath,
    /** The files open, each with its text as it stands, unsaved edits included. */
    private val openTexts: () -> Map<FilePath, String>,
    /** Opens a file at a match: its editor, where it opened. */
    private val opener: (ProjectFind.Hit) -> CodeEditor?,
    /** Runs a jump to a match, kept for going back from ([Navigation.jump]). */
    private val jump: (() -> Unit) -> Unit = { it() },
) {
    var visible by mutableStateOf(false)
        private set
    var query by mutableStateOf(FindQuery(""))
    var mask by mutableStateOf("")
    var result by mutableStateOf(ProjectFind.Result.NONE)
        private set
    var searching by mutableStateOf(false)
        private set
    var chosen by mutableIntStateOf(0)

    /**
     * Which of the places drawing it (each code editor showing, the window) shows its popup: one, so it opens once and
     * its field alone takes the keyboard, however many draw it.
     */
    internal var drawnBy: Any? by mutableStateOf(null)

    /** Where its popup begins in the window, null while it does not show. */
    internal var left: Float? by mutableStateOf(null)

    /** Counts the times it was opened, so its field takes the keyboard each time. */
    var opened by mutableIntStateOf(0)
        private set

    // The open files' texts the last search read, which the preview shows as they were searched.
    private var texts: Map<FilePath, String> = emptyMap()
    // Directory walk cached for the lifetime of one open popup session so typing doesn't re-walk disk every keystroke.
    private var sessionRoot: FilePath? = null
    private var sessionOpened = -1
    private var sessionFiles: List<FilePath>? = null

    /** [file]'s text as the last search read it. */
    fun textOf(file: FilePath): String? = texts[file] ?: CodeDocuments.decodeFile(file)

    /** The project's directory, all of whose text files are searched. */
    val root: FilePath get() = directory()

    /** Opens it, [selected] text (on one line) as what to look for. */
    fun open(selected: String?) {
        if (!selected.isNullOrEmpty() && '\n' !in selected) query = query.copy(text = selected)
        sessionFiles = null
        visible = true
        opened++
    }

    fun close() {
        visible = false
        sessionFiles = null
    }

    /** Searches every text file for the query as it stands, the open ones' unsaved text as it stands. */
    suspend fun search() {
        val query = query
        val mask = mask
        val open = openTexts()
        val dir = root
        val session = opened
        val cached = if (sessionRoot == dir && sessionOpened == session) sessionFiles else null
        texts = open
        searching = true
        try {
            val (walked, found) = withContext(ditto.ide.ioDispatcher) {
                val files = cached ?: ProjectFind.files(dir)
                files to ProjectFind.search(dir, query, mask, open, cachedFiles = files) { CodeDocuments.decode(it)?.text }
            }
            if (visible && session == opened && dir == root) {
                sessionRoot = dir
                sessionOpened = session
                sessionFiles = walked
            }
            if (query == this.query && mask == this.mask) {
                result = found
                chosen = 0
            }
        } finally {
            searching = false
        }
    }

    /** Opens [hit]'s file at the match, selected, as IntelliJ opens a usage. */
    fun go(hit: ProjectFind.Hit) {
        close()
        jump {
            val editor = opener(hit) ?: return@jump
            val length = editor.buffer.offsetOf(editor.buffer.end)
            editor.selectOne(editor.buffer.placeOf(hit.start.coerceIn(0, length)), editor.buffer.placeOf(hit.end.coerceIn(0, length)))
            editor.reveal(centre = true)
        }
    }

    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val alt = event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed
        val hits = result.hits
        when {
            event.key == Key.Escape -> close()
            event.key == Key.DirectionDown -> chosen = (chosen + 1).coerceAtMost(hits.lastIndex.coerceAtLeast(0))
            event.key == Key.DirectionUp -> chosen = (chosen - 1).coerceAtLeast(0)
            event.key == Key.PageDown -> chosen = (chosen + PAGE).coerceAtMost(hits.lastIndex.coerceAtLeast(0))
            event.key == Key.PageUp -> chosen = (chosen - PAGE).coerceAtLeast(0)
            event.key == Key.Enter || event.key == Key.NumPadEnter -> hits.getOrNull(chosen)?.let(::go) ?: return false
            alt && event.key == Key.C -> query = query.copy(matchCase = !query.matchCase)
            alt && event.key == Key.W -> query = query.copy(words = !query.words)
            alt && event.key == Key.X -> query = query.copy(regex = !query.regex)
            else -> return false
        }
        return true
    }

    /** Ctrl+Shift+F from an editor: opens it with what [editor] has selected. */
    fun editorKey(event: KeyEvent, editor: CodeEditor): Boolean {
        if (event.type != KeyEventType.KeyDown || CodeEditor.FIND_IN_FILES in editor.keymapCommands) return false
        val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
        if (!(control && event.isShiftPressed && event.key == Key.F)) return false
        open(editor.primary.takeIf { !it.empty }?.let(editor::selected))
        return true
    }

    private companion object {
        const val PAGE = 10
    }
}

/**
 * Find in files, over the editor while [state] shows it. Every place that shows code may draw it; the first to come
 * draws it, and when that one goes, the next.
 */
@Composable
fun ProjectFindPopup(state: ProjectFindState) {
    val me = remember { Any() }
    DisposableEffect(state) {
        onDispose { if (state.drawnBy === me) state.drawnBy = null }
    }
    if (state.drawnBy == null) SideEffect { if (state.drawnBy == null) state.drawnBy = me }
    val shown = state.visible && state.drawnBy === me
    // Searched again as the query or the mask changes, a moment after the last key, as IntelliJ's popup searches.
    if (shown) LaunchedEffect(state) {
        snapshotFlow { state.query to state.mask }.collectLatest {
            delay(120)
            state.search()
        }
    }
    // Escape is left to the fields first, which take back what was typed in them.
    HitsPopup(shown, { state.left = it }, state::close, { it.key != Key.Escape && state.key(it) }) {
        ProjectFindContent(state, it.onKeyEvent { event -> event.key == Key.Escape && state.key(event) })
    }
}

/** Find in files' own content: the query and the mask, the matches and the chosen one in its file. */
@Composable
fun ProjectFindContent(state: ProjectFindState, modifier: Modifier = Modifier.fillMaxSize()) {
    val result = state.result
    val count = when {
        result.error != null -> "Bad regex: {why}".loc("why" to result.error)
        state.query.text.isEmpty() -> ""
        state.searching && result.hits.isEmpty() -> "Searching…"
        result.hits.isEmpty() -> "No matches".loc
        else -> "${result.hits.size}${if (result.more) "+" else ""} matches in ${result.files} files"
    }
    val search = remember { FocusRequester() }
    val mask = remember { FocusRequester() }
    HitsPanel(
        "Find in files".loc, DittoIcons.Search, count, result.error != null, result.hits, state.root, state.chosen, { state.chosen = it },
        onOpen = state::go, onClose = state::close, textOf = state::textOf, modifier = modifier,
    ) {
        QueryField(
            state.query, { state.query = it }, "Search in every file of the project".loc, state.opened, working = false,
            Modifier.focusRequester(search), onTab = { mask.requestFocus() },
        )
        PropertyRow("File mask".loc) {
            LiveField(state.mask, { state.mask = it }, "File mask".loc, Modifier.weight(1f).focusRequester(mask).tabsBack { search.requestFocus() }, "*.kt, !*.md")
        }
    }
}
