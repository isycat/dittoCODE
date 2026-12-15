package ditto.ide

import toolkit.ui.middleButtonAutoScroll
import toolkit.files.FilePath
import toolkit.files.shown
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.Separator
import toolkit.ui.TextInput
import toolkit.ui.Theme
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeThemes
import ditto.ide.code.CodeView
import ditto.ide.code.FindQuery
import ditto.ide.code.FoundMatches
import ditto.ide.code.ProjectFind

/**
 * Find in Files for a project, as IntelliJ's (Ctrl+Shift+F): what to look for, with case, words and regular expression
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

    /** Counts the times it was opened, so its field takes the keyboard each time. */
    var opened by mutableIntStateOf(0)
        private set
    val focus = FocusRequester()

    // The open files' texts the last search read, which the preview shows as they were searched.
    private var texts: Map<FilePath, String> = emptyMap()

    /** [file]'s text as the last search read it. */
    fun textOf(file: FilePath): String? = texts[file] ?: CodeDocuments.decodeFile(file)

    /** The project's directory, all of whose text files are searched. */
    val root: FilePath get() = directory()

    /** Opens it, [selected] text (on one line) as what to look for. */
    fun open(selected: String?) {
        if (!selected.isNullOrEmpty() && '\n' !in selected) query = query.copy(text = selected)
        visible = true
        opened++
    }

    fun close() {
        visible = false
    }

    /** Searches every text file for the query as it stands, the open ones' unsaved text as it stands. */
    suspend fun search() {
        val query = query
        val mask = mask
        val open = openTexts()
        texts = open
        searching = true
        try {
            val found = withContext(Dispatchers.IO) { ProjectFind.search(root, query, mask, open) { CodeDocuments.decode(it)?.text } }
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
 * Find in Files, over the editor while [state] shows it. Every place that shows code may draw it; the first to come
 * draws it, and when that one goes, the next.
 */
@Composable
fun ProjectFindPopup(state: ProjectFindState) {
    val me = remember { Any() }
    DisposableEffect(state) {
        onDispose { if (state.drawnBy === me) state.drawnBy = null }
    }
    if (state.drawnBy == null) SideEffect { if (state.drawnBy == null) state.drawnBy = me }
    if (!state.visible || state.drawnBy !== me) return
    // Searched again as the query or the mask changes, a moment after the last key, as IntelliJ's popup searches.
    LaunchedEffect(state) {
        snapshotFlow { state.query to state.mask }.collectLatest {
            delay(120)
            state.search()
        }
    }
    EditorPopup(
        onDismissRequest = state::close, alignment = Alignment.TopCenter, offset = IntOffset(0, 60), focusable = true,
        onPreviewKeyEvent = state::key,
    ) { ProjectFindContent(state) }
}

/** Find in Files' own content: the query, the matches and the chosen one in its file. */
@Composable
fun ProjectFindContent(state: ProjectFindState) {
    LaunchedEffect(state.opened) { state.focus.requestFocus() }
    val colors = Theme.colors
    val result = state.result
    Column(
        Modifier.size(900.dp, 640.dp).background(colors.panelRaised, RoundedCornerShape(8.dp))
            .border(1.dp, colors.borderStrong, RoundedCornerShape(8.dp)).padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Find in Files".loc, style = Theme.type.heading)
            Spacer(Modifier.weight(1f))
            val count = when {
                result.error != null -> "Bad regex: {why}".loc("why" to result.error)
                state.query.text.isEmpty() -> ""
                state.searching && result.hits.isEmpty() -> "Searching…"
                else -> "${result.hits.size}${if (result.more) "+" else ""} matches in ${result.files} files"
            }
            Label(count, style = Theme.type.small, color = if (result.error != null) colors.error else colors.textSecondary)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextInput(
                    state.query.text, { state.query = state.query.copy(text = it) }, placeholder = "Search in every file of the project".loc, live = true,
                    // What was looked for last selected as it opens, to type over; not again at each key.
                    focusRequester = state.focus, selectOnFocus = true,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FindToggles(state.query) { state.query = it }
                        }
                    },
                )
            }
            Spacer(Modifier.width(10.dp))
            Label("File mask".loc, style = Theme.type.small, color = colors.textSecondary)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.width(160.dp)) { TextInput(state.mask, { state.mask = it }, placeholder = "*.kt, !*.md", live = true) }
        }
        Spacer(Modifier.height(8.dp))
        val list = rememberLazyListState()
        LaunchedEffect(state.chosen, result) { if (result.hits.isNotEmpty()) list.scrollToItem((state.chosen - 4).coerceAtLeast(0)) }
        LazyColumn(Modifier.fillMaxWidth().weight(0.42f).middleButtonAutoScroll(list), state = list) {
            itemsIndexed(result.hits) { index, hit ->
                HitRow(hit, state.root, index == state.chosen, onChoose = { state.chosen = index }) { state.go(hit) }
            }
        }
        Separator()
        result.hits.getOrNull(state.chosen)?.let { hit ->
            val text = remember(hit.file, result) { state.textOf(hit.file) ?: hit.lineText }
            HitPreview(hit, text, result.hits, state.root, Modifier.fillMaxWidth().weight(0.58f))
        } ?: Spacer(Modifier.weight(0.58f))
    }
}

/**
 * One match: its line, the match in it marked, and its file and line number at the end. A click chooses it and a double
 * click opens it, as IntelliJ's Find in Files list; with [openOnClick] a click opens it, as its usages popup.
 */
@Composable
internal fun HitRow(hit: ProjectFind.Hit, root: FilePath, chosen: Boolean, onChoose: () -> Unit, openOnClick: Boolean = false, onOpen: () -> Unit) {
    val colors = Theme.colors
    val match = CodeThemes.current.palette.searchMatch
    Row(
        Modifier.fillMaxWidth().height(22.dp).background(if (chosen) colors.selection else Color.Transparent)
            // A click chooses it, a double click opens it, as IntelliJ's list does.
            .pointerInput(hit, openOnClick) {
                if (openOnClick) detectTapGestures(onTap = { onOpen() }) else detectTapGestures(onDoubleTap = { onOpen() }, onTap = { onChoose() })
            }.padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(line(hit, match), Modifier.weight(1f), style = Theme.type.mono.copy(color = colors.text), maxLines = 1, softWrap = false)
        Spacer(Modifier.width(10.dp))
        val relative = relativePath(hit.file, root)
        Label("${relative.substringAfterLast('/')} ${hit.line + 1}", style = Theme.type.small, color = colors.textMuted)
    }
}

/** [hit]'s line without its indent, the match marked as the theme marks found text. */
private fun line(hit: ProjectFind.Hit, match: Color): AnnotatedString {
    val text = hit.lineText
    val indent = text.length - text.trimStart().length
    val from = (hit.column - indent).coerceAtLeast(0)
    val shown = text.substring(indent)
    val to = (from + (hit.end - hit.start)).coerceAtMost(shown.length)
    return buildAnnotatedString {
        append(shown.substring(0, from.coerceAtMost(shown.length)))
        withStyle(SpanStyle(background = match, fontWeight = FontWeight.Bold)) { append(shown.substring(from.coerceAtMost(shown.length), to)) }
        append(shown.substring(to))
    }
}

/** The chosen match in its file holding [text], read only, the file's matches among [hits] shown, scrolled to it. */
@Composable
internal fun HitPreview(hit: ProjectFind.Hit, text: String, hits: List<ProjectFind.Hit>, root: FilePath, modifier: Modifier) {
    val editor = remember(hit.file, text) { CodeEditor(text, ditto.ide.code.FileLanguages.shared.languageOf(hit.file), readOnly = true) }
    DisposableEffect(editor) { onDispose { editor.close() } }
    LaunchedEffect(editor, hit) {
        val inFile = hits.filter { it.file == hit.file }
        val length = editor.buffer.offsetOf(editor.buffer.end)
        if (inFile.all { it.end <= length }) {
            editor.showFound(FoundMatches(inFile.map { it.start }.toIntArray(), inFile.map { it.end }.toIntArray(), inFile.indexOf(hit), editor.revision))
            editor.selectOne(editor.buffer.placeOf(hit.start), editor.buffer.placeOf(hit.end))
            editor.reveal(centre = true)
        }
    }
    Column(modifier) {
        Spacer(Modifier.height(6.dp))
        Label(relativePath(hit.file, root), style = Theme.type.small, color = Theme.colors.textSecondary)
        Spacer(Modifier.height(4.dp))
        CodeView(editor, CodeThemes.current, Modifier.fillMaxSize())
    }
}

/** [file] from [root], `/` between names and `..` for each name it lies outside [root]; where they share no root, [file] whole. */
internal fun relativePath(file: FilePath, root: FilePath): String {
    if (file.root != root.root) return file.shown
    val from = root.names
    val to = file.names
    var common = 0
    while (common < from.size && common < to.size && from[common] == to[common]) common++
    return (List(from.size - common) { ".." } + to.drop(common)).joinToString("/")
}
