package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.isycat.compose.ditto.QuickSearch
import com.isycat.compose.ditto.SearchItem
import com.isycat.compose.ditto.SearchState
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.SymbolMatch
import ditto.ide.code.kotlin.KotlinOutlined
import toolkit.text.loc

/**
 * One declaration of a file as File Structure shows it: its [name], what more it says ([detail]: a function's
 * parameters and type, a property's type), a one-letter [mark] of its kind in [tint] (as the completion list marks
 * kinds), where its name is ([at]), the code it spans ([start] to [end]) and the declarations in it.
 */
class StructureNode(
    val name: String, val detail: String?, val mark: String, val tint: Color,
    val at: Place, val start: Place, val end: Place, val children: List<StructureNode> = emptyList(),
)

/** What the Kotlin analysis says is declared, marked as the completion list marks its kind. */
internal fun structureNode(declared: KotlinOutlined): StructureNode {
    val (mark, tint) = KotlinCompletion.mark(declared.kind)
    return StructureNode(declared.name, declared.detail, mark, tint, declared.at, declared.start, declared.end, declared.children.map(::structureNode))
}

/**
 * File Structure, as IntelliJ's (Ctrl+F12; VS Code's Ctrl+Shift+O): the open file's declarations as a tree over the
 * editor, the innermost at the caret chosen as it opens; letters typed keep the declarations whose names match them
 * ([SymbolMatch]) and those holding them, the best match chosen; Enter goes to the chosen one's name. Its box, and what
 * its keys do, are the shared quick search's ([QuickSearch]).
 */
class FileStructureState {
    var visible by mutableStateOf(false)
        private set

    /** The file's declarations; null while they are being worked out. */
    var tree by mutableStateOf<List<StructureNode>?>(null)
        private set

    /** What is typed and chosen, made anew each time it opens. */
    internal var search by mutableStateOf(SearchState(first = ::first))
        private set
    val query: String get() = search.query
    val chosen: Int get() = search.chosen

    /** The rows what is typed keeps, each declaration with its depth and its name's matched letters. */
    val rows: List<Row> get() = rowsBy(query)

    class Row(val node: StructureNode, val depth: Int, val at: IntArray?)

    internal var drawnBy: Any? by mutableStateOf(null)
    var opened by mutableIntStateOf(0)
        private set

    private var editor: CodeEditor? = null
    private var find: (suspend () -> List<StructureNode>)? = null

    /** Enter was pressed before the tree was there: the chosen one is gone to as it is. */
    private var goesFirst = false

    /** Opens it over [editor], whose declarations [find] works out. */
    fun open(editor: CodeEditor, find: suspend () -> List<StructureNode>) {
        this.editor = editor
        this.find = find
        tree = null
        search = SearchState(first = ::first)
        goesFirst = false
        visible = true
        opened++
    }

    fun close() {
        visible = false
        editor = null
        find = null
    }

    /** Works the tree out and chooses the innermost declaration at the caret, or the best match of what is typed by then. */
    suspend fun load() {
        val find = find ?: return
        val editor = editor ?: return
        val found = find()
        if (this.editor !== editor) return
        tree = found
        search.chosen = first(query)
        if (goesFirst) rows.getOrNull(chosen)?.let { go(it.node) }
        goesFirst = false
    }

    /** What [rowsBy] gave last, for which tree and text: a letter asks for the same more than once. */
    private var kept: Triple<List<StructureNode>?, String, List<Row>>? = null

    /** The declarations [typed] matches and those holding them. */
    private fun rowsBy(typed: String): List<Row> {
        val tree = tree
        kept?.let { (of, by, rows) -> if (of === tree && by == typed) return rows }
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
        add(tree.orEmpty(), 0)
        kept = Triple(tree, typed, out)
        return out
    }

    /** Which of the rows [typed] keeps is chosen as it is typed: the best match, or with nothing typed the innermost at the caret. */
    private fun first(typed: String): Int {
        val rows = rowsBy(typed)
        if (typed.isNotBlank()) return rows.indices.filter { rows[it].at != null }.maxByOrNull { SymbolMatch.score(rows[it].node.name, typed, rows[it].at!!) } ?: 0
        val caret = editor?.primary?.caret ?: return 0
        return rows.indexOfLast { it.node.start <= caret && caret <= it.node.end }.coerceAtLeast(0)
    }

    /** Puts the caret at [node]'s name. */
    fun go(node: StructureNode) = go(node, editor)

    internal fun go(node: StructureNode, editor: CodeEditor?) {
        if (editor == null) return
        close()
        val place = editor.buffer.clamp(node.at)
        editor.selectOne(place)
        editor.reveal(centre = true)
    }

    /** Sees each key before the box does: Enter goes to what the text finds as it is now, not as the last frame listed it. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
        goesFirst = enter && tree == null
        if (enter) rows.getOrNull(chosen)?.let { go(it.node) }
        return enter
    }

    /** What the box lists for [typed]. */
    internal fun items(typed: String): List<SearchItem> {
        val editor = editor
        return rowsBy(typed).map { row ->
            val node = row.node
            SearchItem(
                node.name, detail = node.detail.orEmpty().removePrefix(":").trim(), verb = "goes there".loc, mark = node.mark, iconColor = node.tint,
                matched = row.at?.asList().orEmpty(), depth = row.depth,
                // The box closes before it runs this.
            ) { go(node, editor) }
        }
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
    SearchPopup(state::close, state::key) { FileStructureContent(state) }
}

/** File Structure's own content: what is typed and the tree it keeps. */
@Composable
fun FileStructureContent(state: FileStructureState) {
    val tree = state.tree
    val find = remember(tree, state.opened) { state::items }
    DittoParts {
        QuickSearch(
            state.search, find, state::close, placeholder = "Go to declaration".loc, shades = true,
            nothing = { query -> if (tree == null) "" else if (query.isBlank()) "No declarations".loc else "No declarations match".loc },
        )
    }
}
