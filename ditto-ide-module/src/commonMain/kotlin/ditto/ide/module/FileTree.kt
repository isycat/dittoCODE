package ditto.ide.module

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.ContextMenu
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.MenuEntry
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.MenuLine
import com.isycat.compose.ditto.ScrollHints
import com.isycat.compose.ditto.Tree
import com.isycat.compose.ditto.TreeItem
import com.isycat.editormodule.Command
import ditto.ide.Disk
import ditto.ide.DittoParts
import ditto.ide.FileMark
import ditto.ide.code.FileLanguages
import ditto.ide.gradle.CodeRoot
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.text.loc
import toolkit.ui.Theme
import toolkit.ui.middleButtonAutoScroll

/**
 * A directory's files as a tree, as IDEs show a project's: directories first, each opening and closing with a click, a file
 * opening in its tab with a click; under a source root (`src/main/kotlin`, or where the build puts one), a package
 * holding nothing but one package shown as one row with it, their names joined by dots (`com.isycat.game`), as IntelliJ
 * IDEA compacts middle packages: the source root and the directories above it, and every directory outside one, stay directories;
 * what tools keep (`.git`, `build`, `.gradle`) dimmed. Read as directories open, so a large directory costs only what shows.
 *
 * A right-click offers a new file or directory in the directory clicked (or the one the file clicked is in, or the top directory
 * clicked beside the rows), and renaming or deleting what was clicked. Ctrl and Shift choose several, which copy and
 * delete together; a name is typed in a row where it will go, Enter
 * making it, Escape leaving it. Each kind of file has its own icon and colour ([FileMark]). Deleting asks first, through [onDelete].
 */
@Composable
fun FileTree(workspace: IdeDirectory, modifier: Modifier = Modifier, onDelete: (List<FilePath>) -> Unit) {
    val dir = workspace.dir
    val front = workspace.front
    val open = remember(dir) { androidx.compose.runtime.mutableStateListOf(dir) }
    var refresh by remember { mutableStateOf(0) }
    var naming by remember { mutableStateOf<Naming?>(null) }
    // What a click picked, which F2 renames, Enter opens and Delete deletes (ux-standards K13) while the tree has the keys; the file in front, till one is clicked.
    // Several with Ctrl or Shift, the one chosen last at the end, which what takes one file acts on.
    var selected by remember(dir) { mutableStateOf(emptyList<FilePath>()) }
    // Read again now and then, so files other programs make or delete show.
    LaunchedEffect(dir) {
        while (true) {
            kotlinx.coroutines.delay(2_000)
            refresh++
        }
    }
    LaunchedEffect(front) { if (front != null) selected = listOf(front) }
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
        TreeRows { shown ->
            rows(dir, shown, visibility::within, isIgnoredDir = visibility::isNaturallyIgnored, sourceRoot = workspace::sourceRootOf)
                .map { if (it.directory) it else it.copy(mark = FileMark.of(it.path)) }
        }
    }
    // A name typed that is made or left: its row goes with the rows read after it, so what it made takes its place at once.
    var named by remember { mutableStateOf<Naming?>(null) }
    val treeFocus = remember { FocusRequester() }
    var treeFocused by remember { mutableStateOf(false) }
    // Whether the keys were the tree's (or its name field's) as a name was made: its field goes, and the keys come back to the tree.
    var refocus by remember { mutableStateOf(false) }
    LaunchedEffect(tree) {
        // Read again as the build's model comes, which says where its source roots are, and as a file is set to another language.
        tree.follow({ TreeRows.Ask(open.toList(), listOf(refresh, ditto.ide.gradle.ProjectBuilds.revision, visibility.choice, named, FileLanguages.shared.choices)) }) {
            if (named != null && naming === named) naming = null
        }
    }
    // Once the name field has left the composition (its leaving takes focus with it), the keys go back to the tree.
    LaunchedEffect(naming) {
        if (naming == null && refocus) {
            refocus = false
            treeFocus.requestFocus()
        }
    }
    fun done(typed: Naming) {
        refocus = treeFocused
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
            selected = listOf(copied.last())
            refresh++
        }
    }
    fun rename(path: FilePath) {
        naming = Naming(path.parent ?: dir, Disk.isDirectory(path), renaming = path)
        refresh++
    }
    fun fold(directory: FilePath, opens: Boolean) {
        if (opens) { if (directory !in open) open.add(directory) } else open.remove(directory)
        refresh++
    }
    // What a delete takes of [paths]: not the directory shown, and nothing that goes with a directory among them.
    fun deletable(paths: List<FilePath>): List<FilePath> = paths.filter { path -> path != dir && paths.none { it != path && path.startsWith(it) } }
    // What a right click on [row] offers, or beside the rows where null: in the top directory.
    fun menu(row: TreeRow?): List<MenuEntry> {
        val into = when {
            row == null -> dir
            row.directory -> row.path
            else -> row.path.parent ?: dir
        }
        fun keys(command: Command) = workspace.label(command).orEmpty()
        // A right click on one of several chosen acts on them all; on another row, the tree has chosen that one alone.
        val on = when {
            row == null -> emptyList()
            row.path in selected -> selected
            else -> listOf(row.path)
        }
        return buildList {
            add(MenuItem("New file".loc, DittoIcons.NoteAdd) { startNaming(into, directory = false) })
            add(MenuItem("New directory".loc, DittoIcons.CreateNewFolder) { startNaming(into, directory = true) })
            add(MenuLine)
            if (row != null) add(MenuItem("Copy".loc, DittoIcons.ContentCopy, keys(Command.COPY)) { FileClipboard.copy(on) })
            add(MenuItem("Paste".loc, DittoIcons.ContentPaste, keys(Command.PASTE), enabled = FileClipboard.paths().isNotEmpty()) { pasteInto(into) })
            if (row != null) {
                add(MenuLine)
                if (on.size == 1) add(MenuItem("Rename…".loc, DittoIcons.Edit, keys(Command.RENAME)) { rename(row.path) })
                add(MenuItem("Delete".loc, DittoIcons.Delete, keys(Command.DELETE), deletes = true) { deletable(on).takeIf { it.isNotEmpty() }?.let(onDelete) })
            }
        }
    }
    val pending = naming
    val opened = open.toSet()
    val read = tree.items
    val items = remember(read, opened, pending) {
        // As they were read, but while a name is typed or a directory just pressed is being read.
        if (pending == null && read.opened == opened) read.all else buildList {
            // A new name's row goes first in its directory, as IntelliJ's and VS Code's do.
            fun made(at: FilePath, depth: Int) {
                if (pending != null && pending.renaming == null && pending.dir == at) add(pending.item(depth))
            }
            made(dir, 0)
            rows.forEach { row ->
                add(row.item(row.directory && row.path in opened))
                if (row.directory) made(row.path, row.depth + 1)
            }
        }
    }
    Box(
        modifier.fillMaxSize().background(Theme.colors.panel)
            .onPreviewKeyEvent { event ->
                // The keymap's file pane commands ([FileCommand]), on the file chosen; not while a name is being
                // typed, whose keys reach its field.
                if (event.type != KeyEventType.KeyDown || naming != null) return@onPreviewKeyEvent false
                val command = workspace.commandOf(event) ?: return@onPreviewKeyEvent false
                val path = selected.lastOrNull()
                when (command) {
                    FileCommand.PASTE -> pasteInto(path?.let { if (Disk.isDirectory(it)) it else it.parent } ?: dir)
                    FileCommand.COPY -> FileClipboard.copy(selected.ifEmpty { return@onPreviewKeyEvent false })
                    FileCommand.RENAME -> if (path != null && path != dir) rename(path) else return@onPreviewKeyEvent false
                    FileCommand.DELETE -> onDelete(deletable(selected).ifEmpty { return@onPreviewKeyEvent false })
                    FileCommand.OPEN_CHOSEN -> {
                        if (path == null) return@onPreviewKeyEvent false
                        // A file in its own tab (kept), a directory open or closed (K13b).
                        if (Disk.isDirectory(path)) fold(path, path !in open) else workspace.keep(path)
                    }
                }
                true
            },
    ) {
        DittoParts {
            ContextMenu({ menu(null) }, Modifier.fillMaxSize()) {
                ScrollHints(list, Modifier.fillMaxSize().middleButtonAutoScroll(list)) {
                    Tree<Any>(
                        items, selected.toSet(),
                        onChoose = { chosen ->
                            val paths = chosen.filterIsInstance<FilePath>()
                            selected = selected.filter { it in paths } + paths.filter { it !in selected }
                        },
                        Modifier.fillMaxSize().padding(horizontal = 4.dp)
                            .focusRequester(treeFocus)
                            .onFocusChanged { treeFocused = it.hasFocus },
                        onOpen = { path, opens -> fold(path as FilePath, opens) },
                        // A second press soon after the first keeps a file's tab (ux-standards W13); a directory's own press has folded it.
                        onEnter = { path -> tree.byPath[path]?.let { if (!it.directory) workspace.keep(it.path) } },
                        onPress = { path -> tree.byPath[path]?.let { if (it.directory) fold(it.path, it.path !in open) else workspace.preview(it.path) } },
                        onRename = { key, typed ->
                            if (key is Naming) {
                                workspace.create(key.dir, typed, key.directory)?.let { created ->
                                    var at = created.parent
                                    while (at != null && at != dir && at.startsWith(dir)) {
                                        if (at !in open) open.add(at)
                                        at = at.parent
                                    }
                                    selected = listOf(created)
                                    naming?.let(::done)
                                }
                            } else {
                                val old = key as FilePath
                                workspace.rename(old, typed)?.let { moved ->
                                    for (i in open.indices) {
                                        val entry = open[i]
                                        if (entry.startsWith(old)) open[i] = moved.resolve(entry.relativeTo(old))
                                    }
                                    selected = listOf(moved)
                                    naming?.let(::done)
                                }
                            }
                        },
                        onNaming = { next -> if (next != null) rename(next as FilePath) else naming?.let(::done) },
                        naming = pending?.let { it.renaming ?: it },
                        menu = { key -> tree.byPath[key]?.let(::menu).orEmpty() },
                        files = true,
                        lazy = list,
                    )
                }
            }
            // Over the rows' top right, as VS Code's explorer has its actions.
            visibility.Menu(Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 6.dp))
        }
    }
}

/**
 * A name being typed: of a new file or directory in [dir], whose row it then is, or, where [renaming], the new name of that.
 * Enter or leaving makes it, Escape leaves it.
 */
private class Naming(val dir: FilePath, val directory: Boolean, val renaming: FilePath? = null) {
    fun item(depth: Int): TreeItem<Any> = TreeItem(
        this, "", depth, if (directory) DittoIcons.Folder else DittoIcons.Description,
        asks = if (directory) "Directory name".loc else "File name (a/b.kt makes directory a too)".loc,
    )

    // The row's key in the list: each naming's own.
    override fun toString(): String = "naming ${hashCode()}"
}

/**
 * A row of the tree: a file or directory, how deep it lies, and what it shows as: its name, or for a package holding nothing
 * but one package, the names down to the last such, joined by dots, [path] being that last directory. A source root's row
 * says which it is ([root]): its icon is a source or a test directory's. A file's icon is its [mark].
 */
data class TreeRow(val path: FilePath, val depth: Int, val directory: Boolean, val tooling: Boolean, val label: String = path.name, val root: CodeRoot? = null, val mark: FileMark? = null)

/**
 * The rows a file tree shows, read by [read] off the interface's thread: a disk that is slow to answer (a network drive, a
 * virus scanner, a disk asleep) never holds a frame. The rows read last stay until the next are there.
 */
internal class TreeRows(private val read: (open: List<FilePath>) -> List<TreeRow>) {
    var shown: List<TreeRow> by mutableStateOf(emptyList())
        private set

    /** The rows [shown], by what each is of. */
    var byPath: Map<FilePath, TreeRow> = emptyMap()
        private set

    /** The rows [shown] as the tree draws them. */
    var items: Items = Items(emptySet(), emptyList())
        private set

    /** The items of the rows read with the directories [opened]. */
    class Items(val opened: Set<FilePath>, val all: List<TreeItem<Any>>)

    /** What a read is asked for: the directories [open], and what else ([since]) has it read again as it changes. */
    data class Ask(val open: List<FilePath>, val since: List<Any?>)

    /**
     * Reads the rows [ask] asks for, and again each time that changes, one read at a time: what changes during a read makes
     * one more after it. [onRead] runs with each read's rows in place. Rows read as they were change nothing that shows.
     */
    suspend fun follow(ask: () -> Ask, onRead: () -> Unit) {
        // Asked once outside the flow, so what it reads is there before the flow's first snapshot, which cannot read state
        // that another thread makes after it: the languages chosen, first read as a file opens, beside this (CODE-56, TEST-27).
        ask()
        snapshotFlow(ask).conflate().collect { asked ->
            val (rows, paths, drawn) = withContext(ditto.ide.ioDispatcher) {
                val rows = read(asked.open)
                val opened = asked.open.toSet()
                Triple(rows, rows.associateBy { it.path }, Items(opened, rows.map { it.item(it.directory && it.path in opened) }))
            }
            // Newer asks (a directory opened meanwhile) are read next; these rows are right for what was asked before.
            byPath = paths
            // The same rows opened alike are the same items still, and nothing is drawn again.
            if (rows != shown || drawn.opened != items.opened) items = drawn
            shown = rows
            onRead()
        }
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
    val openSet = if (open.size > 4) open.toHashSet() else null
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
            if (if (openSet != null) last in openSet else last in open) walk(last, depth + 1, dim, packaged || root != null)
        }
    }
    walk(dir, 0, false, sourceRoot(dir) != null)
    return out
}

private fun TreeRow.item(opened: Boolean): TreeItem<Any> = TreeItem(
    path, label, depth,
    icon = when {
        mark != null -> mark.icon
        root == CodeRoot.SOURCE -> DittoIcons.FolderCode
        root == CodeRoot.TEST -> DittoIcons.FolderCheck
        else -> DittoIcons.Folder
    },
    color = mark?.color ?: Color.Unspecified,
    open = if (directory) opened else null,
    suppressed = tooling,
)
