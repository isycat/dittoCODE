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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.TextInput
import toolkit.ui.Theme
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.SymbolMatch

/**
 * One declaration of a file as File Structure shows it: its [name], what more it says ([detail]: a function's
 * parameters and type, a property's type), a one-letter [mark] of its kind in [tint] (as the completion list marks
 * kinds), where its name is ([at]), the code it spans ([start] to [end]) and the declarations in it.
 */
class StructureNode(
    val name: String, val detail: String?, val mark: String, val tint: Color,
    val at: Place, val start: Place, val end: Place, val children: List<StructureNode> = emptyList(),
)

/**
 * File Structure, as IntelliJ's (Ctrl+F12; VS Code's Ctrl+Shift+O): the open file's declarations as a tree over the
 * editor, the innermost at the caret chosen as it opens; letters typed keep the declarations whose names match them
 * ([SymbolMatch]) and those holding them, the best match chosen; Up and Down choose, Enter goes to the chosen one's
 * name, Escape closes.
 */
class FileStructureState {
    var visible by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set

    /** The file's declarations; null while they are being worked out. */
    var tree by mutableStateOf<List<StructureNode>?>(null)
        private set
    var chosen by mutableIntStateOf(0)

    /** The rows shown: the tree as the query keeps it, each declaration with its depth and its name's matched letters. */
    var rows by mutableStateOf(emptyList<Row>())
        private set

    class Row(val node: StructureNode, val depth: Int, val at: IntArray?)

    internal var drawnBy: Any? by mutableStateOf(null)
    var opened by mutableIntStateOf(0)
        private set
    val focus = FocusRequester()

    private var editor: CodeEditor? = null
    private var find: (suspend () -> List<StructureNode>)? = null

    /** Opens it over [editor], whose declarations [find] works out. */
    fun open(editor: CodeEditor, find: suspend () -> List<StructureNode>) {
        this.editor = editor
        this.find = find
        query = ""
        tree = null
        rows = emptyList()
        visible = true
        opened++
    }

    fun close() {
        visible = false
        editor = null
        find = null
    }

    /** Works the tree out and chooses the innermost declaration at the caret. */
    suspend fun load() {
        val find = find ?: return
        val editor = editor ?: return
        val found = find()
        if (this.editor !== editor) return
        tree = found
        filter(query)
        val caret = editor.primary.caret
        chosen = rows.indexOfLast { it.node.start <= caret && caret <= it.node.end }.coerceAtLeast(0)
    }

    /** Keeps the declarations [typed] matches and those holding them, choosing the best match. */
    fun filter(typed: String) {
        query = typed
        val tree = tree ?: return
        val out = ArrayList<Row>()
        fun add(nodes: List<StructureNode>, depth: Int): Boolean {
            var any = false
            for (node in nodes) {
                val at = if (typed.isBlank()) null else SymbolMatch.indices(node.name, typed)
                val mark = out.size
                out += Row(node, depth, at)
                val inner = add(node.children, depth + 1)
                if (typed.isBlank() || at != null || inner) any = true else out.removeAt(mark)
            }
            return any
        }
        add(tree, 0)
        rows = out
        if (typed.isNotBlank()) {
            chosen = out.indices.filter { out[it].at != null }.maxByOrNull { SymbolMatch.score(out[it].node.name, typed, out[it].at!!) } ?: 0
        } else chosen = chosen.coerceIn(0, out.lastIndex.coerceAtLeast(0))
    }

    /** Puts the caret at [node]'s name. */
    fun go(node: StructureNode) {
        val editor = editor ?: return
        close()
        val place = editor.buffer.clamp(node.at)
        editor.selectOne(place)
        editor.reveal(centre = true)
    }

    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val last = rows.lastIndex.coerceAtLeast(0)
        when (event.key) {
            Key.Escape -> close()
            Key.DirectionDown -> chosen = (chosen + 1).coerceAtMost(last)
            Key.DirectionUp -> chosen = (chosen - 1).coerceAtLeast(0)
            Key.PageDown -> chosen = (chosen + ROWS).coerceAtMost(last)
            Key.PageUp -> chosen = (chosen - ROWS).coerceAtLeast(0)
            Key.Enter, Key.NumPadEnter -> rows.getOrNull(chosen)?.let { go(it.node) } ?: return false
            else -> return false
        }
        return true
    }

    companion object {
        /** How many rows show at most at once. */
        const val ROWS = 18
    }
}

/** File Structure over the editor while [state] shows it; drawn by one of the places showing code, as [ProjectFindPopup]. */
@Composable
fun FileStructurePopup(state: FileStructureState) {
    val me = remember { Any() }
    DisposableEffect(state) {
        onDispose { if (state.drawnBy === me) state.drawnBy = null }
    }
    if (state.drawnBy == null) SideEffect { if (state.drawnBy == null) state.drawnBy = me }
    if (!state.visible || state.drawnBy !== me) return
    LaunchedEffect(state.opened) { state.load() }
    EditorPopup(
        onDismissRequest = state::close, alignment = Alignment.TopCenter, offset = IntOffset(0, 60), focusable = true,
        onPreviewKeyEvent = state::key,
    ) { FileStructureContent(state) }
}

/** File Structure's own content: what is typed and the tree it keeps. */
@Composable
fun FileStructureContent(state: FileStructureState) {
    LaunchedEffect(state.opened) { state.focus.requestFocus() }
    val colors = Theme.colors
    val rows = state.rows
    Column(
        Modifier.width(560.dp).background(colors.panelRaised, RoundedCornerShape(8.dp))
            .border(1.dp, colors.borderStrong, RoundedCornerShape(8.dp)).padding(10.dp),
    ) {
        TextInput(state.query, state::filter, placeholder = "Go to declaration".loc, live = true, focusRequester = state.focus)
        Spacer(Modifier.height(6.dp))
        val list = rememberLazyListState()
        LaunchedEffect(state.chosen, rows) { if (rows.isNotEmpty()) list.scrollToItem((state.chosen - FileStructureState.ROWS / 2).coerceAtLeast(0)) }
        val shown = rows.size.coerceIn(3, FileStructureState.ROWS)
        Box(Modifier.fillMaxWidth().height((22 * shown).dp)) {
            if (state.tree?.isEmpty() == true || (rows.isEmpty() && state.query.isNotBlank())) {
                Label(if (state.query.isBlank()) "No declarations".loc else "No declarations match".loc, Modifier.padding(6.dp), style = Theme.type.small, color = colors.textMuted)
            }
            DittoParts {
                ScrollHints(list, Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxWidth().middleButtonAutoScroll(list), state = list) {
                        itemsIndexed(rows) { index, row -> StructureRow(row, index == state.chosen) { state.go(row.node) } }
                    }
                }
            }
        }
    }
}

/** One declaration: indented by its depth, its kind's mark, its name with the typed letters bold, and its detail. */
@Composable
private fun StructureRow(row: FileStructureState.Row, chosen: Boolean, onOpen: () -> Unit) {
    val colors = Theme.colors
    val node = row.node
    Row(
        Modifier.fillMaxWidth().height(22.dp).background(if (chosen) colors.selection else Color.Transparent)
            .pointerInput(node) { detectTapGestures(onTap = { onOpen() }) }.padding(start = (6 + 16 * row.depth).dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(node.tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Label(node.mark, style = Theme.type.small, color = node.tint)
        }
        Spacer(Modifier.width(8.dp))
        val at = row.at
        // Its name, then its detail straight after it, as code reads: `area(): Double`.
        val text = buildAnnotatedString {
            var next = 0
            for ((i, c) in node.name.withIndex()) {
                if (at != null && next < at.size && at[next] == i) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(c) }
                    next++
                } else append(c)
            }
            node.detail?.let { detail -> withStyle(SpanStyle(color = colors.textSecondary)) { append(detail) } }
        }
        BasicText(text, Modifier.weight(1f), style = Theme.type.mono.copy(color = colors.text), maxLines = 1, softWrap = false)
    }
}
