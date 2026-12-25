package ditto.ide.module

import ditto.ide.tell
import com.isycat.compose.ditto.Tone
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.extension.EditorPanel
import ditto.ide.Disk
import toolkit.files.FilePath
import com.isycat.editormodule.extension.PanelPlace
import com.isycat.editormodule.extension.PanelSide
import toolkit.text.loc
import toolkit.ui.Button
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.Theme
import kotlinx.coroutines.withContext

/**
 * The IDE's file tree as a panel of any host that works in a directory ([IdeDirectory]): docked at the left, its files and
 * directories, the README previewed as the directory opens, and deleting asked first. With no directory open, it says so.
 */
object FilesPanel : EditorPanel<PanelPlace> {
    override val id = "FILES"
    override val title = "Files"
    override val icon = Icons.Directory
    override val side = PanelSide.LEFT

    @Composable
    override fun Content(place: PanelPlace, modifier: Modifier) {
        val directory = IdeDirectory.of(place.documents)
        if (directory == null) {
            Box(modifier.fillMaxSize().background(Theme.colors.panel).padding(12.dp)) {
                Label("No directory open".loc, style = Theme.type.small, color = Theme.colors.textMuted)
            }
            return
        }
        LaunchedEffect(directory) { directory.previewReadme() }
        FileTree(directory, modifier) { directory.deleting = it }
        directory.deleting?.let { path ->
            DeletePrompt(path, directory.unsavedUnder(path), onDelete = { directory.deleting = null; directory.delete(path) }, onCancel = { directory.deleting = null })
        }
    }
}

/** Asks before [path] is deleted (to the recycle bin where the system has one), naming the unsaved files that go with it. */
@Composable
internal fun DeletePrompt(path: FilePath, unsaved: List<IdeTab>, onDelete: () -> Unit, onCancel: () -> Unit) {
    ModuleDialog(
        "Delete".loc, onClose = onCancel,
        onPreviewKey = { event ->
            when {
                event.type != KeyEventType.KeyDown -> false
                event.key == Key.Enter || event.key == Key.NumPadEnter -> true.also { onDelete() }
                event.key == Key.Escape -> true.also { onCancel() }
                else -> false
            }
        },
    ) { modifier ->
        Column(modifier.padding(18.dp)) {
            Label("Delete {file}?".loc("file" to path.name), style = Theme.type.heading)
            Spacer(Modifier.height(8.dp))
            val directory = Disk.isDirectory(path)
            val names = unsaved.joinToString { it.title }
            val said = when {
                unsaved.isEmpty() && directory -> "The directory and everything in it go to the recycle bin.".loc
                unsaved.isEmpty() -> "It goes to the recycle bin.".loc
                directory -> "The directory and everything in it go to the recycle bin, and the unsaved changes to {files} are lost.".loc("files" to names)
                else -> "It goes to the recycle bin, and the unsaved changes to {files} are lost.".loc("files" to names)
            }
            Label(said, style = Theme.type.body, color = Theme.colors.textSecondary, maxLines = 3)
            Spacer(Modifier.weight(1f))
            Row {
                Spacer(Modifier.weight(1f))
                Button("Cancel".loc, onClick = onCancel)
                Spacer(Modifier.width(8.dp))
                Button("Delete".loc, primary = true, onClick = onDelete)
            }
        }
    }
}

/**
 * What the IDE draws over its host's main window ([com.isycat.editormodule.extension.EditorExtensionHost.layer]), whichever panels
 * show: Find in Files, which the code's keys and the host's menu open, and, in a directory, a build that Gradle could not
 * read said once for each new failure: its files are analysed as the build last was.
 */
@Composable
internal fun IdeLayer(place: PanelPlace) {
    // The code taken outside the composition: a host's opening of a file, off the interface's thread, may make it while a
    // composition runs, and state made then is newer than that composition's snapshot (IDE-124).
    val code = androidx.compose.runtime.produceState<IdeCode?>(null, place.documents) { value = IdeCode.of(place.documents) }.value
    if (code != null) ditto.ide.ProjectFindPopup(code.projectFind)
    val directory = IdeDirectory.of(place.documents) ?: return
    LaunchedEffect(directory) { directory.opened() }
    LaunchedEffect(directory) {
        var told: String? = null
        // The builds made before the flow's first snapshot, which cannot read state another thread makes after it (TEST-27).
        val builds = ditto.ide.gradle.ProjectBuilds
        androidx.compose.runtime.snapshotFlow { builds.revision }.collect {
            // Its build is found on the disk: off the interface's thread.
            val failure = withContext(ditto.ide.ioDispatcher) { builds.failureOf(directory.dir) }
            if (failure != null && failure != told) (code ?: IdeCode.of(place.documents)).documents.tell(failure, Tone.Failed)
            told = failure
        }
    }
}
