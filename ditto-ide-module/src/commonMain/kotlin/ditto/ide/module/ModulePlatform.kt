package ditto.ide.module

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import toolkit.files.FilePath

/** The person's documents directory, else their home directory: where a file never saved is offered to go. */
internal expect fun documentsDirectory(): FilePath

/** Moves [path] to the system's recycle bin, where it has one: whether it went. */
internal expect fun systemTrash(path: FilePath): Boolean

/** The id of the program the module runs in (`dittocode`), whose directory in a project is its own: dimmed in the files. */
internal expect val productId: String

/**
 * What the file tree shows of the directory [dir]: dotfiles and what git ignores hidden, each until the person shows it
 * from the eye's menu ([Menu]), one choice for every file panel of every program, kept for the next start.
 */
internal class TreeVisibility(dir: FilePath) {
    private val visibility = toolkit.ui.FileVisibility.shared

    // git's rules for the work tree holding the directory, read once as the tree opens it (the rows are made as it draws).
    private val ignore = kotlinx.coroutines.runBlocking { toolkit.files.GitIgnore.of(dir) }

    /** The choice as it stands, read as state: what the rows are remembered by. */
    val choice: Any get() = visibility.dotfiles to visibility.ignored

    /** Whether an entry of the directory [within] shows, by its name and whether it is a directory, as now chosen. */
    fun within(within: FilePath): (name: String, directory: Boolean) -> Boolean = kotlinx.coroutines.runBlocking { visibility.filter(ignore).within(within) }

    /** The eye at the panel's top right, with what it shows. */
    @Composable
    fun Menu(modifier: Modifier) = toolkit.ui.FileVisibilityMenu(visibility, modifier)
}

/** [content] as a dialog [title]d over the program's window, closed by [onClose]; [onPreviewKey] sees its keys first. */
@Composable
internal expect fun ModuleDialog(title: String, onClose: () -> Unit, onPreviewKey: (KeyEvent) -> Boolean, content: @Composable (Modifier) -> Unit)

/**
 * The files copied in the file pane, on the system clipboard as a file list where the platform keeps one, so a file
 * manager pastes them and files it copied paste here; else kept in the process.
 */
expect object FileClipboard {
    fun copy(paths: List<FilePath>)

    /** The files copied last, here or in a file manager. */
    fun paths(): List<FilePath>
}
