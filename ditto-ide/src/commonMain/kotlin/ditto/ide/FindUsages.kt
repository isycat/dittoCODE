package ditto.ide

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import ditto.ide.code.CodeEditor
import ditto.ide.code.ProjectFind
import toolkit.text.loc
import toolkit.files.FilePath
import toolkit.files.shown

/**
 * Find Usages, as IntelliJ's (Alt+F7): every use across the module of what the name at the caret stands for, its
 * declaration left out, each listed with its line and file, in the order of the files and their text; the chosen one
 * shown in its file below. Up and Down choose, Enter or a click opens it there, Escape closes. The uses are rename's
 * (a language's [Usages]).
 */
class FindUsagesState(
    private val directory: () -> FilePath,
    /** Opens a file: its editor, where it opened. */
    private val opener: (FilePath) -> CodeEditor?,
    /** Runs a jump to a use, kept for going back from ([Navigation.jump]). */
    private val jump: (() -> Unit) -> Unit = { it() },
) {
    var visible by mutableStateOf(false)
        private set

    /** The name whose uses are listed. */
    var name by mutableStateOf("")
        private set

    /** Whether the list is of implementations ([showImplementations]) rather than uses. */
    var implementations by mutableStateOf(false)
        private set
    var hits by mutableStateOf(emptyList<ProjectFind.Hit>())
        private set
    var chosen by mutableIntStateOf(0)

    /** Which of the places drawing it shows its popup: one, as [ProjectFindState.drawnBy]. */
    internal var drawnBy: Any? by mutableStateOf(null)

    /** Where its popup begins in the window, null while it does not show. */
    internal var left: Float? by mutableStateOf(null)

    /** Counts the times it was shown, so its list takes the keyboard each time. */
    var shown by mutableIntStateOf(0)
        private set
    internal val focus = FocusRequester()

    // The texts the uses were found in, which the preview shows as they were.
    private var texts: Map<FilePath, String> = emptyMap()

    /** The project's directory, which the files' paths are shown from. */
    val root: FilePath get() = directory()

    /** [file]'s text as the uses were found in it. */
    fun textOf(file: FilePath): String? = texts[file]

    /** Shows [uses], as the texts they were found in hold them: whether there are any besides the declaration, where there are none nothing shows. */
    fun show(uses: Usages): Boolean = show(uses, implementing = false)

    /**
     * Go to Implementation, as IntelliJ's: [found] (each implementation's own name, none of them declared) listed as uses
     * are, under their own heading; one alone opened at once. Whether there were any.
     */
    fun showImplementations(found: Usages): Boolean = show(found, implementing = true)

    private fun show(uses: Usages, implementing: Boolean): Boolean {
        val found = hits(uses) { uses.texts[it] }
        if (found.isEmpty()) return false
        if (implementing && found.size == 1) {
            go(found.single())
            return true
        }
        implementations = implementing
        texts = uses.texts
        name = uses.name
        hits = found
        chosen = 0
        visible = true
        shown++
        return true
    }

    fun close() {
        visible = false
    }

    /** Opens [hit]'s file at the use, its name selected, as IntelliJ opens a usage. */
    fun go(hit: ProjectFind.Hit) {
        close()
        jump {
            val editor = opener(hit.file) ?: return@jump
            val length = editor.buffer.offsetOf(editor.buffer.end)
            editor.selectOne(editor.buffer.placeOf(hit.start.coerceIn(0, length)), editor.buffer.placeOf(hit.end.coerceIn(0, length)))
            editor.reveal(centre = true)
        }
    }

    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val last = hits.lastIndex.coerceAtLeast(0)
        when (event.key) {
            Key.Escape -> close()
            Key.DirectionDown -> chosen = (chosen + 1).coerceAtMost(last)
            Key.DirectionUp -> chosen = (chosen - 1).coerceAtLeast(0)
            Key.PageDown -> chosen = (chosen + PAGE).coerceAtMost(last)
            Key.PageUp -> chosen = (chosen - PAGE).coerceAtLeast(0)
            Key.MoveHome -> chosen = 0
            Key.MoveEnd -> chosen = last
            Key.Enter, Key.NumPadEnter -> hits.getOrNull(chosen)?.let(::go) ?: return false
            else -> return false
        }
        return true
    }

    companion object {
        private const val PAGE = 10

        /**
         * [uses] as the list shows them: each use but the declaration's own name, with its line, in the order of the
         * files' paths and then of their text; [textOf] gives a file's text, null where it cannot be read (its uses left out).
         */
        fun hits(uses: Usages, textOf: (FilePath) -> String?): List<ProjectFind.Hit> {
            val hits = ArrayList<ProjectFind.Hit>()
            for ((file, ranges) in uses.byFile.entries.sortedBy { it.key.shown }) {
                val text = textOf(file) ?: continue
                val declared = uses.declared[file].orEmpty()
                var line = 0
                var lineStart = 0
                for (range in ranges.sortedBy { it.first }) {
                    if (range.first in declared || range.last >= text.length) continue
                    // Lines counted on from the last use's.
                    while (true) {
                        val next = text.indexOf('\n', lineStart)
                        if (next < 0 || next >= range.first) break
                        line++
                        lineStart = next + 1
                    }
                    val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
                    hits += ProjectFind.Hit(file, range.first, range.last + 1, line, range.first - lineStart, text.substring(lineStart, lineEnd))
                }
            }
            return hits
        }
    }
}

/** Find Usages over the editor while [state] shows it; drawn by one of the places showing code, as [ProjectFindPopup]. */
@Composable
fun FindUsagesPopup(state: FindUsagesState) {
    val me = remember { Any() }
    DisposableEffect(state) {
        onDispose { if (state.drawnBy === me) state.drawnBy = null }
    }
    if (state.drawnBy == null) SideEffect { if (state.drawnBy == null) state.drawnBy = me }
    HitsPopup(state.visible && state.drawnBy === me, { state.left = it }, state::close, state::key) { FindUsagesContent(state, it) }
}

/** Find Usages' own content: the name, its uses and the chosen one in its file. */
@Composable
fun FindUsagesContent(state: FindUsagesState, modifier: Modifier = Modifier.fillMaxSize()) {
    LaunchedEffect(state.shown) { state.focus.requestFocus() }
    val hits = state.hits
    val files = hits.distinctBy { it.file }.size
    val count = if (state.implementations) "{count} implementation".loc(hits.size, "{count} implementations") else "{count} usage".loc(hits.size, "{count} usages")
    HitsPanel(
        if (state.implementations) "Implementations of {name}".loc("name" to state.name) else "Usages of {name}".loc("name" to state.name), null,
        "{usages} in {files}".loc("usages" to count, "files" to "{count} file".loc(files, "{count} files")), false, hits, state.root, state.chosen,
        { state.chosen = it }, onOpen = state::go, onClose = state::close, textOf = state::textOf,
        modifier = modifier.focusRequester(state.focus).focusable(), openOnClick = true,
    )
}
