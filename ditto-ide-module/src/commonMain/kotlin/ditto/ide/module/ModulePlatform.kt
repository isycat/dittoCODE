package ditto.ide.module

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Along
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.Menu
import com.isycat.compose.ditto.MenuItem
import ditto.ide.filesNow
import toolkit.files.FilePath
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.Theme

/** The person's documents directory, else their home directory: where a file never saved is offered to go. */
internal expect fun documentsDirectory(): FilePath

/** Moves [path] to the system's recycle bin, where it has one: whether it went. */
internal expect fun systemTrash(path: FilePath): Boolean

/** The id of the program the module runs in (`dittocode`), whose directory in a project is its own: dimmed in the files. */
internal val productId: String get() = toolkit.files.Product.id

/** Reads git's ignore rules for the work tree holding [dir]; null where it is in none. */
internal fun gitIgnoreOf(dir: FilePath): toolkit.files.GitIgnore? = filesNow { toolkit.files.GitIgnore.of(dir, files = it) }

/** Returns the per-entry git-ignore predicate for [within] under [visibility] and [ignore]. */
internal fun gitFilterWithin(visibility: toolkit.ui.FileVisibility, ignore: toolkit.files.GitIgnore?, within: FilePath): (name: String, directory: Boolean) -> Boolean =
    filesNow { visibility.filter(ignore).within(within) }

/**
 * What the file tree shows of the directory [dir]: dotfiles, git-ignored files, and naturally ignored build/framework
 * directories hidden, each until the person shows it from the eye's menu ([Menu]), one choice for every file panel,
 * kept for the next start.
 */
internal class TreeVisibility(
    dir: FilePath,
    private val visibility: toolkit.ui.FileVisibility = toolkit.ui.FileVisibility.shared,
    private val naturalVisibility: NaturalVisibility = NaturalVisibility.shared,
) {
    private val natural = NaturalIgnores(dir)

    // git's rules for the work tree holding the directory, read once, as the rows are first read (off the interface's thread).
    private val ignore by lazy { gitIgnoreOf(dir) }

    /** The choice as it stands, read as state: what the rows are remembered by. */
    val choice: Any get() = Triple(visibility.dotfiles, visibility.ignored, naturalVisibility.shown)

    /** Whether [name] inside [within] is a naturally ignored build/framework directory (used for dimmed styling when shown). */
    fun isNaturallyIgnored(within: FilePath, name: String, directory: Boolean): Boolean =
        natural.isIgnored(within, name, directory)

    /** Whether an entry of the directory [within] shows, by its name and whether it is a directory, as now chosen. */
    fun within(within: FilePath): (name: String, directory: Boolean) -> Boolean {
        val showDotfiles = visibility.dotfiles
        val showNatural = naturalVisibility.shown
        val insideNatural = natural.isWithinIgnored(within)
        val gitFilter = gitFilterWithin(visibility, ignore, within)
        return { name, directory ->
            if (name.startsWith(".") && !showDotfiles) {
                false
            } else if (natural.isIgnored(within, name, directory) || insideNatural) {
                showNatural
            } else {
                gitFilter(name, directory)
            }
        }
    }

    /** The eye at the panel's top right, with what it shows. */
    @Composable
    fun Menu(modifier: Modifier) {
        var open by remember { mutableStateOf(false) }
        Box(modifier) {
            IconButton(DittoIcons.Visibility, "What the files show".loc, { open = true }, on = open)
            if (open) Menu({ open = false }, along = Along.End) {
                listOf(
                    MenuItem("Dotfiles".loc, checked = visibility.dotfiles) { visibility.showDotfiles(!visibility.dotfiles) },
                    MenuItem("Git-ignored files".loc, checked = visibility.ignored) { visibility.showIgnored(!visibility.ignored) },
                    MenuItem("Build & generated directories".loc, checked = naturalVisibility.shown) { naturalVisibility.show(!naturalVisibility.shown) },
                )
            }
        }
    }
}

/** [content] as a dialog [title]d over the program's window, closed by [onClose]; [onPreviewKey] sees its keys first. */
@Composable
internal expect fun ModuleDialog(title: String, onClose: () -> Unit, onPreviewKey: (KeyEvent) -> Boolean, content: @Composable (Modifier) -> Unit)

/** [ModuleDialog] for a program with one window: a layer of it, as the host frame's own dialogs (LayerWindows). */
@Composable
internal fun LayerDialog(title: String, onClose: () -> Unit, onPreviewKey: (KeyEvent) -> Boolean, content: @Composable (Modifier) -> Unit) {
    EditorPopup(
        onDismissRequest = onClose, alignment = Alignment.Center, focusable = true,
        onPreviewKeyEvent = { event -> onPreviewKey(event) || (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) onClose() } },
    ) {
        Column(Modifier.size(460.dp, 200.dp).background(Theme.colors.panel)) {
            Label(title, Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp), style = Theme.type.label)
            content(Modifier.weight(1f).fillMaxWidth().background(Theme.colors.panel))
        }
    }
}

/**
 * The files copied in the file pane, on the system clipboard as a file list where the platform keeps one, so a file
 * manager pastes them and files it copied paste here; else kept in the process.
 */
expect object FileClipboard {
    fun copy(paths: List<FilePath>)

    /** The files copied last, here or in a file manager. */
    fun paths(): List<FilePath>
}
