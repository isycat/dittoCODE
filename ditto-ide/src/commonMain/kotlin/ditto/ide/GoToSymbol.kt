package ditto.ide

import androidx.compose.foundation.layout.fillMaxSize
import com.isycat.compose.ditto.ScrollHints
import toolkit.ui.middleButtonAutoScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import toolkit.files.FilePath
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.TextInput
import toolkit.ui.Theme
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.SymbolMatch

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
 * matches as typed, best first, each with what it is declared in and its file and line; Up and Down choose, Enter opens
 * the chosen one at its name, Escape closes.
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
    var query by mutableStateOf("")
    var found by mutableStateOf(emptyList<Shown>())
        private set
    var chosen by mutableIntStateOf(0)

    /** Whether the last search is still finding more. */
    var searching by mutableStateOf(false)
        private set

    /** A symbol as listed: where the pattern's letters fall in its name, to mark them. */
    class Shown(val symbol: CodeSymbol, val at: IntArray)

    internal var drawnBy: Any? by mutableStateOf(null)
    var opened by mutableIntStateOf(0)
        private set
    val focus = FocusRequester()

    val root: FilePath get() = directory()

    /** Counts the times more of the project was read ([SymbolSource.changes]). */
    val changes: StateFlow<Int> get() = source.changes

    /** Opens it, [selected] text (a name on one line) as what to look for. */
    fun open(selected: String?) {
        if (!selected.isNullOrBlank() && '\n' !in selected) query = selected.trim()
        source.refresh()
        visible = true
        opened++
    }

    fun close() {
        visible = false
    }

    /** Searches for the query as it stands, as each language finds, best first. */
    suspend fun search() {
        val pattern = query
        if (pattern.isBlank()) {
            found = emptyList()
            return
        }
        searching = true
        try {
            source.find(pattern).collect { symbols ->
                if (pattern != query) return@collect
                val keptChoice = found.getOrNull(chosen)?.symbol
                found = symbols.mapNotNull { symbol -> SymbolMatch.indices(symbol.name, pattern)?.let { Shown(symbol, it) } }
                    .sortedWith(compareByDescending<Shown> { SymbolMatch.score(it.symbol.name, pattern, it.at) }.thenBy { it.symbol.name }.thenBy { it.symbol.file.toString() })
                    .take(LIMIT)
                chosen = keptChoice?.let { kept -> found.indexOfFirst { it.symbol === kept } }?.takeIf { it >= 0 } ?: 0
            }
        } finally {
            searching = false
        }
    }

    /** Opens [symbol]'s file at its name. */
    fun go(symbol: CodeSymbol) {
        close()
        jump {
            val editor = opener(symbol.file) ?: return@jump
            val place = editor.buffer.clamp(symbol.place)
            editor.selectOne(place)
            editor.reveal(centre = true)
        }
    }

    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val last = found.lastIndex.coerceAtLeast(0)
        when (event.key) {
            Key.Escape -> close()
            Key.DirectionDown -> chosen = (chosen + 1).coerceAtMost(last)
            Key.DirectionUp -> chosen = (chosen - 1).coerceAtLeast(0)
            Key.PageDown -> chosen = (chosen + ROWS).coerceAtMost(last)
            Key.PageUp -> chosen = (chosen - ROWS).coerceAtLeast(0)
            Key.Enter, Key.NumPadEnter -> found.getOrNull(chosen)?.let { go(it.symbol) } ?: return false
            else -> return false
        }
        return true
    }

    companion object {
        /** How many rows show at once. */
        const val ROWS = 14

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
    EditorPopup(
        onDismissRequest = state::close, alignment = Alignment.TopCenter, offset = IntOffset(0, 60), focusable = true,
        onPreviewKeyEvent = state::key,
    ) { GoToSymbolContent(state) }
}

/** Go to Symbol's own content: the name typed and the symbols it matches. */
@Composable
fun GoToSymbolContent(state: GoToSymbolState) {
    LaunchedEffect(state.opened) { state.focus.requestFocus() }
    val colors = Theme.colors
    val found = state.found
    Column(
        Modifier.width(680.dp).background(colors.panelRaised, RoundedCornerShape(8.dp))
            .border(1.dp, colors.borderStrong, RoundedCornerShape(8.dp)).padding(10.dp),
    ) {
        TextInput(
            state.query, { state.query = it }, placeholder = "Go to symbol".loc, live = true,
            // What was looked for last selected as it opens, to type over, as IntelliJ's popup keeps it.
            focusRequester = state.focus, selectOnFocus = true,
        )
        Spacer(Modifier.height(6.dp))
        val list = rememberLazyListState()
        // The chosen row clear of the fade below it, two rows high.
        LaunchedEffect(state.chosen, found) { if (found.isNotEmpty()) list.scrollToItem((state.chosen - GoToSymbolState.ROWS + 3).coerceAtLeast(0)) }
        Box(Modifier.fillMaxWidth().height((22 * GoToSymbolState.ROWS).dp)) {
            if (found.isEmpty() && state.query.isNotBlank() && !state.searching) {
                Label("No symbols match".loc, Modifier.padding(6.dp), style = Theme.type.small, color = colors.textMuted)
            }
            DittoParts {
                ScrollHints(list, Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxWidth().middleButtonAutoScroll(list), state = list) {
                        itemsIndexed(found) { index, shown ->
                            SymbolRow(shown, state.root, index == state.chosen) { state.go(shown.symbol) }
                        }
                    }
                }
            }
        }
    }
}

/** One symbol: its kind's mark, its name with the typed letters bold, what it is declared in, and its file and line. */
@Composable
private fun SymbolRow(shown: GoToSymbolState.Shown, root: FilePath, chosen: Boolean, onOpen: () -> Unit) {
    val colors = Theme.colors
    val symbol = shown.symbol
    Row(
        Modifier.fillMaxWidth().height(22.dp).background(if (chosen) colors.selection else Color.Transparent)
            .pointerInput(symbol) { detectTapGestures(onTap = { onOpen() }) }.padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(symbol.tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Label(symbol.mark, style = Theme.type.small, color = symbol.tint)
        }
        Spacer(Modifier.width(8.dp))
        BasicText(marked(symbol.name, shown.at), style = Theme.type.mono.copy(color = colors.text), maxLines = 1, softWrap = false)
        Spacer(Modifier.width(10.dp))
        Label(symbol.container.orEmpty(), Modifier.weight(1f), style = Theme.type.small, color = colors.textSecondary, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Label("${relativePath(symbol.file, root).substringAfterLast('/')} ${symbol.place.line + 1}", style = Theme.type.small, color = colors.textMuted, maxLines = 1)
    }
}

/** [name], the letters at [at] bold. */
private fun marked(name: String, at: IntArray): AnnotatedString = buildAnnotatedString {
    var next = 0
    for ((i, c) in name.withIndex()) {
        if (next < at.size && at[next] == i) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(c) }
            next++
        } else append(c)
    }
}
