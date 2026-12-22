package ditto.ide.module

import toolkit.ui.middleButtonAutoScroll
import ditto.ide.Disk
import toolkit.files.FilePath
import ditto.ide.gradle.CodeRoot
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import ditto.ide.code.Language
import toolkit.text.loc
import toolkit.ui.Icon
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.MenuItem
import toolkit.ui.PopupMenu
import toolkit.ui.TextInput
import toolkit.ui.Theme
import toolkit.ui.WindowPlace
import toolkit.ui.awaitPress
import toolkit.ui.rememberHover
import toolkit.ui.windowPlace
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/**
 * A directory's files as a tree, as IDEs show a project's: directories first, each opening and closing with a click, a file
 * opening in its tab with a click; under a source root (`src/main/kotlin`, or where the build puts one), a package
 * holding nothing but one package shown as one row with it, their names joined by dots (`com.isycat.game`), as IntelliJ
 * IDEA compacts middle packages: the source root and the directories above it, and every directory outside one, stay directories;
 * what tools keep (`.git`, `build`, `.gradle`) dimmed. Read as directories open, so a large directory costs only what shows.
 *
 * A right-click offers a new file or directory in the directory clicked (or the one the file clicked is in, or the top directory
 * clicked beside the rows), and renaming or deleting what was clicked; a name is typed in a row where it will go, Enter
 * making it, Escape leaving it. Deleting asks first, through [onDelete].
 */
@Composable
fun FileTree(workspace: IdeDirectory, modifier: Modifier = Modifier, onDelete: (FilePath) -> Unit) {
    val dir = workspace.dir
    val front = workspace.front
    val open = remember(dir) { androidx.compose.runtime.mutableStateListOf(dir) }
    var refresh by remember { mutableStateOf(0) }
    var naming by remember { mutableStateOf<Naming?>(null) }
    var menu by remember { mutableStateOf<TreeMenu?>(null) }
    // What a click picked, which F2 renames, Enter opens and Delete deletes (ux-standards K13) while the tree has the keys; the file in front, till one is clicked.
    var selected by remember(dir) { mutableStateOf<FilePath?>(null) }
    val keys = remember { FocusRequester() }
    var lastClick by remember { mutableStateOf<Pair<FilePath, TimeSource.Monotonic.ValueTimeMark>?>(null) }
    val place = remember { WindowPlace() }
    // Read again now and then, so files other programs make or delete show.
    LaunchedEffect(dir) {
        while (true) {
            kotlinx.coroutines.delay(2_000)
            refresh++
        }
    }
    LaunchedEffect(front) { if (front != null) selected = front }
    // The file in front shows: the directories it lies in open, as VS Code's explorer reveals it.
    LaunchedEffect(front) {
        var at = front?.parent
        while (at != null && at != dir && at.startsWith(dir)) {
            if (at !in open) open.add(at)
            at = at.parent
        }
    }
    // The project's Kotlin is made ready to analyse, so a file opened from here shows its hints soon.
    LaunchedEffect(dir) { ditto.ide.code.kotlin.KotlinFollow.ready(dir, IdeDirectory.sourceDirectoryOf(dir)) }
    // What shows: dotfiles, git-ignored files, and naturally ignored build directories hidden until the eye's menu shows them.
    val visibility = remember(dir) { TreeVisibility(dir) }
    val tree = remember(dir) {
        TreeRows { shown -> rows(dir, shown, visibility::within, isIgnoredDir = visibility::isNaturallyIgnored, sourceRoot = workspace::sourceRootOf) }
    }
    // A name typed that is made or left: its row goes with the rows read after it, so what it made takes its place at once.
    var named by remember { mutableStateOf<Naming?>(null) }
    LaunchedEffect(tree) {
        // The builds made before the flow's first snapshot, which cannot read state another thread makes after it (TEST-27).
        val builds = ditto.ide.gradle.ProjectBuilds.also { it.revision }
        // Read again as the build's model comes, which says where its source roots are.
        tree.follow({ TreeRows.Ask(open.toList(), listOf(refresh, builds.revision, visibility.choice, named)) }) {
            if (named != null && naming === named) naming = null
        }
    }
    fun done(typed: Naming) {
        named = typed
        refresh++
    }
    val rows = tree.shown
    val list = rememberLazyListState()
    fun startNaming(into: FilePath, directory: Boolean) {
        if (into != dir && into !in open) open.add(into)
        naming = Naming(into, directory)
        refresh++
    }
    fun pasteInto(into: FilePath) {
        val copied = FileClipboard.paths().mapNotNull { workspace.copy(it, into) }
        if (copied.isNotEmpty()) {
            if (into != dir && into !in open) open.add(into)
            selected = copied.last()
            refresh++
        }
    }
    Box(
        modifier.fillMaxSize().background(Theme.colors.panel).windowPlace(place)
            .focusRequester(keys).focusable()
            .onKeyEvent { event ->
                // The keymap's file pane commands ([FileCommand]), on the file chosen; not while a name is being
                // typed, whose keys reach its field.
                if (event.type != KeyEventType.KeyDown || naming != null) return@onKeyEvent false
                val command = workspace.commandOf(event) ?: return@onKeyEvent false
                val path = selected
                when (command) {
                    FileCommand.PASTE -> pasteInto(path?.let { if (Disk.isDirectory(it)) it else it.parent } ?: dir)
                    FileCommand.COPY -> FileClipboard.copy(listOf(path ?: return@onKeyEvent false))
                    FileCommand.RENAME -> {
                        if (path == null || path == dir) return@onKeyEvent false
                        naming = Naming(path.parent ?: dir, Disk.isDirectory(path), renaming = path)
                        refresh++
                    }
                    FileCommand.DELETE -> if (path != null && path != dir) onDelete(path) else return@onKeyEvent false
                    FileCommand.OPEN_CHOSEN -> {
                        if (path == null) return@onKeyEvent false
                        // A file in its own tab (kept), a directory open or closed (K13b).
                        if (Disk.isDirectory(path)) {
                            if (!open.remove(path)) open.add(path)
                            refresh++
                        } else workspace.keep(path)
                    }
                }
                true
            }
            .pointerInput(dir) {
            awaitEachGesture {
                val (event, down) = awaitPress()
                // Beside the rows: the top directory's.
                if (event.buttons.isSecondaryPressed) menu = TreeMenu(null, place.at(down.position))
            }
        },
    ) {
        LazyColumn(Modifier.fillMaxSize().middleButtonAutoScroll(list), state = list) {
            val pending = naming
            // A new name's row goes first in its directory, as IntelliJ's and VS Code's do.
            if (pending != null && pending.renaming == null && pending.dir == dir) item(key = "naming") { NameRow(pending, 0, workspace) { done(pending) } }
            items(rows, key = { it.path.text }) { row ->
                if (pending?.renaming == row.path) {
                    NameRow(pending, row.depth, workspace) { done(pending) }
                } else {
                    TreeRow(row, row.path == selected, open.contains(row.path), onSecondary = { at -> selected = row.path; menu = TreeMenu(row, at) }) {
                        selected = row.path
                        keys.requestFocus()
                        if (row.directory) {
                            if (!open.remove(row.path)) open.add(row.path)
                            refresh++
                        } else {
                            // A second click on the same file soon after the first keeps its tab (ux-standards W13).
                            val before = lastClick
                            lastClick = row.path to TimeSource.Monotonic.markNow()
                            if (before != null && before.first == row.path && before.second.elapsedNow().inWholeMilliseconds < DOUBLE_CLICK_MS) workspace.keep(row.path) else workspace.preview(row.path)
                        }
                    }
                }
                if (pending != null && pending.renaming == null && row.directory && pending.dir == row.path) NameRow(pending, row.depth + 1, workspace) { done(pending) }
            }
        }
        // Over the rows' top right, as VS Code's explorer has its actions.
        visibility.Menu(Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 6.dp))
        menu?.let { shown ->
            val row = shown.row
            val into = when {
                row == null -> dir
                row.directory -> row.path
                else -> row.path.parent ?: dir
            }
            val items = buildList {
                add(MenuItem("New file".loc, icon = Icons.File) { startNaming(into, directory = false) })
                add(MenuItem("New directory".loc, icon = Icons.Directory) { startNaming(into, directory = true) })
                add(MenuItem.SEPARATOR)
                if (row != null) add(MenuItem("Copy".loc, workspace.label(com.isycat.editormodule.Command.COPY), Icons.Copy) { FileClipboard.copy(listOf(row.path)) })
                add(MenuItem("Paste".loc, workspace.label(com.isycat.editormodule.Command.PASTE), Icons.Paste, enabled = FileClipboard.paths().isNotEmpty()) { pasteInto(into) })
                if (row != null) {
                    add(MenuItem.SEPARATOR)
                    add(MenuItem("Rename…".loc, workspace.label(com.isycat.editormodule.Command.RENAME), Icons.Rename) { naming = Naming(row.path.parent ?: dir, row.directory, renaming = row.path) })
                    add(MenuItem("Delete".loc, workspace.label(com.isycat.editormodule.Command.DELETE), Icons.Trash) { onDelete(row.path) })
                }
            }
            PopupMenu(items, onDismiss = { menu = null }, at = shown.at)
        }
    }
}

/** The most time between two clicks that make a double click. */
private const val DOUBLE_CLICK_MS = 400L

/** A name being typed: of a new file or directory in [dir], or, where [renaming], the new name of that. */
private class Naming(val dir: FilePath, val directory: Boolean, val renaming: FilePath? = null)

/** A right-click's menu: on [row], or beside the rows where null, at [at] in the window. */
private class TreeMenu(val row: TreeRow?, val at: IntOffset)

/** The row a name is typed in, where what it names will show: Enter makes it, Escape or a click elsewhere leaves it. */
@Composable
private fun NameRow(naming: Naming, depth: Int, workspace: IdeDirectory, onDone: () -> Unit) {
    val focus = remember { FocusRequester() }
    val start = naming.renaming?.name ?: ""
    // Renaming, the name before its extension is picked, to type over, as IntelliJ picks it.
    val picked = naming.renaming?.let { androidx.compose.ui.text.TextRange(0, if (naming.directory) start.length else start.lastIndexOf('.').takeIf { it > 0 } ?: start.length) }
    var focused by remember { mutableStateOf(false) }
    // Made once: Enter makes it, and the field, giving what was typed again as its focus leaves with the row, does not.
    var made by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(24.dp).padding(start = (8 + depth * 14 + 14).dp, end = 8.dp)
            // Left for elsewhere, the name typed is made (the field gives it as focus leaves), or with none, the row goes.
            .onFocusChanged { if (focused && !it.hasFocus) onDone(); focused = it.hasFocus },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (naming.directory) Icons.Directory else Icons.File, size = 14.dp, tint = Theme.colors.textSecondary)
        Spacer(Modifier.width(6.dp))
        TextInput(
            start,
            onCommit = { typed ->
                val renamed = naming.renaming
                when {
                    made -> return@TextInput
                    typed.isBlank() -> {}
                    renamed != null -> workspace.rename(renamed, typed)
                    else -> workspace.create(naming.dir, typed, naming.directory)
                }
                made = true
                onDone()
            },
            Modifier.weight(1f),
            placeholder = if (naming.directory) "Directory name".loc else "File name (a/b.kt makes directory a too)".loc,
            focusRequester = focus,
            onEscape = onDone,
            selection = picked,
        )
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/**
 * A row of the tree: a file or directory, how deep it lies, and what it shows as: its name, or for a package holding nothing
 * but one package, the names down to the last such, joined by dots, [path] being that last directory. A source root's row
 * says which it is ([root]): its icon is a source or a test directory's.
 */
data class TreeRow(val path: FilePath, val depth: Int, val directory: Boolean, val tooling: Boolean, val label: String = path.name, val root: CodeRoot? = null)

/**
 * The rows a file tree shows, read by [read] off the interface's thread: a disk that is slow to answer (a network drive, a
 * virus scanner, a disk asleep) never holds a frame. The rows read last stay until the next are there.
 */
internal class TreeRows(private val read: (open: List<FilePath>) -> List<TreeRow>) {
    var shown: List<TreeRow> by mutableStateOf(emptyList())
        private set

    /** What a read is asked for: the directories [open], and what else ([since]) has it read again as it changes. */
    data class Ask(val open: List<FilePath>, val since: List<Any?>)

    /**
     * Reads the rows [ask] asks for, and again each time that changes, one read at a time: what changes during a read makes
     * one more after it. [onRead] runs with each read's rows in place. Rows read as they were change nothing that shows.
     */
    suspend fun follow(ask: () -> Ask, onRead: () -> Unit) = snapshotFlow(ask).conflate().collect { asked ->
        val rows = withContext(ditto.ide.ioDispatcher) { read(asked.open) }
        // Newer asks (a directory opened meanwhile) are read next; these rows are right for what was asked before.
        shown = rows
        onRead()
    }
}

private val TOOLING by lazy { setOf(".git", ".gradle", ".idea", ".kotlin", ".$productId", "build", "out", "node_modules") }

/**
 * The rows showing: [dir]'s contents that [filter] shows, and the contents of each directory in [open], beneath it. A
 * directory within a source root ([sourceRoot] says which directories are roots, and of what) is a package, and a package holding nothing
 * but one package is joined with it, as IntelliJ's Compact Middle Packages does; no other directory is joined.
 */
fun rows(
    dir: FilePath,
    open: List<FilePath>,
    filter: (FilePath) -> (name: String, directory: Boolean) -> Boolean = { { _, _ -> true } },
    isIgnoredDir: (FilePath, String, Boolean) -> Boolean = { _, _, _ -> false },
    sourceRoot: (FilePath) -> CodeRoot? = { null },
): List<TreeRow> {
    val out = ArrayList<TreeRow>()
    // Each entry's kind asked of the file system once (a stat each), not at every comparison of the sort, and git's
    // rules read once a directory (GitIgnore.within).
    class Entry(val path: FilePath, val directory: Boolean)
    fun listed(dir: FilePath, most: Int = Int.MAX_VALUE): List<Entry> {
        val shows = filter(dir)
        return Disk.list(dir).asSequence().map { Entry(it, Disk.isDirectory(it)) }.filter { shows(it.path.name, it.directory) }.take(most).toList()
    }
    fun walk(dir: FilePath, depth: Int, tooling: Boolean, inRoot: Boolean) {
        val children = listed(dir)
            .sortedWith(compareBy<Entry>({ !it.directory }, { it.path.name.lowercase() }))
        for (entry in children) {
            val child = entry.path
            val dim = tooling || child.name in TOOLING || isIgnoredDir(dir, child.name, entry.directory)
            if (!entry.directory) {
                out += TreeRow(child, depth, false, dim)
                continue
            }
            // A package: down through each that holds nothing but one package.
            val root = sourceRoot(child)
            val packaged = inRoot && root == null
            var last = child
            var label = child.name
            while (packaged) {
                val only = listed(last, most = 2).singleOrNull()
                if (only == null || !only.directory || sourceRoot(only.path) != null) break
                last = only.path
                label += "." + only.path.name
            }
            out += TreeRow(last, depth, true, dim, label, root)
            if (last in open) walk(last, depth + 1, dim, packaged || root != null)
        }
    }
    walk(dir, 0, false, sourceRoot(dir) != null)
    return out
}

// A source root's and a test root's directory icons: the directory with a code mark or a check mark inside, in the
// row's own tint (no colour of their own).
private const val DIRECTORY = "M3 7.5A2 2 0 0 1 5 5.5h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
private val SourceDirectory = Icons.line(DIRECTORY, "M10 10.5l-3 3 3 3", "M14 10.5l3 3-3 3")
private val TestDirectory = Icons.line(DIRECTORY, "M8 13.6l2.7 2.7 5.4-5.4")

@Composable
private fun TreeRow(row: TreeRow, chosen: Boolean, expanded: Boolean, onSecondary: (IntOffset) -> Unit, onClick: () -> Unit) {
    val colors = Theme.colors
    val hover = rememberHover()
    val place = remember { WindowPlace() }
    Row(
        Modifier.fillMaxWidth().height(24.dp)
            .background(if (chosen) colors.selection else if (hover.hovered) colors.hover else Color.Transparent)
            .hoverable(hover.source)
            .windowPlace(place)
            .pointerInput(row.path) {
                awaitEachGesture {
                    val (event, down) = awaitPress()
                    if (event.buttons.isSecondaryPressed) {
                        down.consume()
                        onSecondary(place.at(down.position))
                    } else if (event.buttons.isPrimaryPressed) {
                        down.consume()
                        onClick()
                    }
                }
            }
            .padding(start = (8 + row.depth * 14).dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(14.dp)) {
            if (row.directory) Icon(if (expanded) Icons.ChevronDown else Icons.ChevronRight, size = 12.dp, tint = colors.textMuted)
        }
        val icon = when {
            row.root == CodeRoot.SOURCE -> SourceDirectory
            row.root == CodeRoot.TEST -> TestDirectory
            row.directory -> Icons.Directory
            ditto.ide.code.FileLanguages.shared.languageOf(row.path) !== Language.PLAIN -> Icons.Code
            else -> Icons.File
        }
        Icon(icon, size = 14.dp, tint = if (row.tooling) colors.textDisabled else colors.textSecondary)
        Spacer(Modifier.width(6.dp))
        Label(row.label, style = Theme.type.body, color = if (row.tooling) colors.textMuted else colors.text, maxLines = 1)
    }
}
