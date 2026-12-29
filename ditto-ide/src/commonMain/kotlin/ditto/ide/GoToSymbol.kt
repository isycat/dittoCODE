package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.IntOffset
import com.isycat.compose.ditto.QuickSearch
import com.isycat.compose.ditto.SearchItem
import com.isycat.compose.ditto.SearchState
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.SymbolMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.text.loc
import toolkit.ui.EditorPopup

/**
 * A declaration Go to Symbol lists: its [name], a one-letter [mark] of its kind in [tint] (as the completion list marks
 * kinds), what it is declared in ([container]: a class, a module, a package) and where its name is.
 */
class CodeSymbol(val name: String, val mark: String, val tint: Color, val container: String?, val file: FilePath, val place: Place)

/** The declarations of a project, by name, which its languages' tools find. */
interface SymbolSource {
    /** Counts the times more of the project was read, so a search is made again. */
    val changes: StateFlow<Int>

    /** Reads the project's files that changed since last read, and starts the tools that find its symbols. */
    fun refresh()

    /** The declarations whose names match [pattern] ([SymbolMatch]): each language's as found, the lists so far. */
    fun find(pattern: String): Flow<List<CodeSymbol>>
}

/**
 * Go to Symbol, as IntelliJ's (Ctrl+Alt+Shift+N; VS Code's Ctrl+T): a name typed lists the project's declarations it
 * matches as typed, best first, each with what it is declared in and its file and line. Its box, and what its keys do,
 * are the shared quick search's ([QuickSearch]).
 */
class GoToSymbolState(
    private val source: SymbolSource,
    private val directory: () -> FilePath,
    /** Opens a file: its editor, where it opened. */
    private val opener: (FilePath) -> CodeEditor?,
    /** Runs a jump, kept for going back from ([Navigation.jump]). */
    private val jump: (() -> Unit) -> Unit = { it() },
) {
    var visible by mutableStateOf(false)
        private set

    /** What is typed and chosen, made anew each time it opens. */
    internal var search by mutableStateOf(SearchState())
        private set
    val query: String get() = search.query
    val chosen: Int get() = search.chosen

    /** What the last search found, and the text it searched for: the one before what is typed while a search goes on. */
    var found by mutableStateOf(emptyList<Shown>())
        private set
    private var foundBy by mutableStateOf("")

    /** Whether the last search is still finding more. */
    var searching by mutableStateOf(false)
        private set

    /** Whether nothing matches what is typed now, and nothing more is looked for. */
    internal val none: Boolean get() = query.isNotBlank() && foundBy == query && !searching

    /** Enter was pressed before what is typed was searched for: the first found is opened as it is. */
    private var opensFirst = false

    /** A symbol as listed: where the pattern's letters fall in its name, to mark them. */
    class Shown(val symbol: CodeSymbol, val at: IntArray, internal val score: Int = 0)

    internal var drawnBy: Any? by mutableStateOf(null)

    val root: FilePath get() = directory()

    /** Counts the times more of the project was read ([SymbolSource.changes]). */
    val changes: StateFlow<Int> get() = source.changes

    /** Opens it, [selected] text (a name on one line) as what to look for, else what was last, for typing over. */
    fun open(selected: String?) {
        val name = selected?.trim()?.takeIf { it.isNotEmpty() && '\n' !in selected }
        search = SearchState(name ?: query, selected = true)
        opensFirst = false
        source.refresh()
        visible = true
    }

    fun close() {
        visible = false
    }

    /** Searches for the query as it stands, as each language finds, best first. */
    suspend fun search() {
        val pattern = query
        if (pattern.isBlank()) {
            found = emptyList()
            foundBy = pattern
            return
        }
        searching = true
        try {
            source.find(pattern).collect { symbols ->
                if (pattern != query) return@collect
                val ranked = withContext(Dispatchers.Default) {
                    symbols.mapNotNull { symbol ->
                        SymbolMatch.indices(symbol.name, pattern)?.let { at ->
                            Shown(symbol, at, SymbolMatch.score(symbol.name, pattern, at))
                        }
                    }
                        .sortedWith(compareByDescending<Shown> { it.score }.thenBy { it.symbol.name }.thenBy { it.symbol.file.text })
                        .take(LIMIT)
                }
                if (pattern != query) return@collect
                // More found for the same text leaves the choice where it was.
                val kept = if (foundBy == pattern) found.getOrNull(chosen)?.symbol else null
                found = ranked
                if (foundBy != pattern) search.chosen = search.chosen.coerceIn(0, found.lastIndex.coerceAtLeast(0))
                else search.chosen = found.indexOfFirst { it.symbol === kept }.coerceAtLeast(0)
                foundBy = pattern
                if (opensFirst) found.firstOrNull()?.let { go(it.symbol) }
            }
            if (pattern == query) opensFirst = false
        } finally {
            searching = false
        }
    }

    /** Opens [symbol]'s file at its name. */
    fun go(symbol: CodeSymbol) {
        opensFirst = false
        close()
        jump {
            val editor = opener(symbol.file) ?: return@jump
            val place = editor.buffer.clamp(symbol.place)
            editor.selectOne(place)
            editor.reveal(centre = true)
        }
    }

    /**
     * Sees each key before the box does: Enter opens what the text finds as it is now. Keys come faster than frames and
     * than a search, so what is drawn, or found so far, may be an earlier text's.
     */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
        opensFirst = enter && query.isNotBlank() && (foundBy != query || found.isEmpty() && searching)
        if (enter && !opensFirst) found.getOrNull(chosen)?.let { go(it.symbol) }
        return enter
    }

    companion object {
        /** How many symbols are listed at most. */
        const val LIMIT = 500
    }
}

/** Go to Symbol over the editor while [state] shows it; drawn by one of the places showing code, as [ProjectFindPopup]. */
@Composable
fun GoToSymbolPopup(state: GoToSymbolState) {
    val me = remember { Any() }
    DisposableEffect(state) {
        onDispose { if (state.drawnBy === me) state.drawnBy = null }
    }
    if (state.drawnBy == null) SideEffect { if (state.drawnBy == null) state.drawnBy = me }
    if (!state.visible || state.drawnBy !== me) return
    // Searched at each key, and again as more of the project is read.
    LaunchedEffect(state) {
        combine(snapshotFlow { state.query }, state.changes) { query, _ -> query }.collectLatest { state.search() }
    }
    SearchPopup(state::close, state::key) { GoToSymbolContent(state) }
}

/** Go to Symbol's own content: the name typed and the symbols it matches. */
@Composable
fun GoToSymbolContent(state: GoToSymbolState) {
    val found = state.found
    val items = remember(found) {
        found.map { shown ->
            val symbol = shown.symbol
            SearchItem(
                symbol.name, "${symbol.file.name} ${symbol.place.line + 1}", detail = symbol.container.orEmpty(), verb = "opens".loc,
                mark = symbol.mark, iconColor = symbol.tint, matched = shown.at.asList(),
            ) { state.go(symbol) }
        }
    }
    val find = remember(items) { { query: String -> if (query.isBlank()) emptyList() else items } }
    DittoParts {
        QuickSearch(
            state.search, find, state::close, placeholder = "Go to symbol".loc, shades = true,
            nothing = { if (state.none) "No symbols match".loc else "" },
        )
    }
}

/** [content], a [QuickSearch], over the whole window it is drawn in, [onKey] seeing each key first. */
@Composable
internal fun SearchPopup(onDismiss: () -> Unit, onKey: (KeyEvent) -> Boolean, content: @Composable () -> Unit) =
    EditorPopup(onDismissRequest = onDismiss, at = IntOffset.Zero, focusable = true, onPreviewKeyEvent = onKey, content = content)
