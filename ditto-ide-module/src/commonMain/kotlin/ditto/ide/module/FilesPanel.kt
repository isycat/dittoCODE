package ditto.ide.module

import ditto.ide.tell
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.Dialog
import com.isycat.compose.ditto.Tone
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.extension.EditorPanel
import ditto.ide.CODE_KEYS
import ditto.ide.Disk
import ditto.ide.DittoParts
import ditto.ide.IdeKeys
import ditto.ide.code.CodeEditor
import toolkit.appshell.keys.KeyAction
import toolkit.files.FilePath
import com.isycat.editormodule.extension.PanelPlace
import com.isycat.editormodule.extension.PanelSide
import toolkit.text.loc
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.OverWindow
import toolkit.ui.Theme
import kotlinx.coroutines.withContext

/**
 * The IDE's file tree as a panel of any host that works in a directory ([IdeDirectory]): docked at the left, its files and
 * directories, the README previewed as the directory opens, and deleting asked first. With no directory open it offers to open one beside a
 * document, and is not there beside the start page.
 */
object FilesPanel : EditorPanel<PanelPlace> {
    override val id = "FILES"
    override val title = "Files"
    override val icon = Icons.Directory
    override val side = PanelSide.LEFT

    override fun showsAlone(place: PanelPlace): Boolean = place.documents.workspace != null

    /** Find in files, with no file open and in Preferences too; a file in front hears its key itself ([IdeTab.keyLeft]). */
    override fun keyActions(place: PanelPlace): List<KeyAction> = listOf(
        KeyAction(IdeKeys.of(CODE_KEYS, CodeEditor.FIND_IN_FILES), enabled = { place.documents.workspace != null }) { IdeCode.of(place.documents).projectFind.open(null) },
    )

    @Composable
    override fun Content(place: PanelPlace, modifier: Modifier) {
        val directory = IdeDirectory.of(place.documents)
        if (directory == null) {
            Column(modifier.fillMaxSize().background(Theme.colors.panel).padding(12.dp), Arrangement.spacedBy(8.dp)) {
                Label("No directory open".loc, style = Theme.type.small, color = Theme.colors.textMuted)
                DittoParts { Button("Open a directory…".loc, place.documents::chooseDirectory) }
            }
            return
        }
        LaunchedEffect(directory) { directory.previewReadme() }
        FileTree(directory, modifier) { directory.deleting = it }
        val paths = directory.deleting
        if (paths.isNotEmpty()) DeletePrompt(
            paths, directory.unsavedUnder(paths),
            onDelete = { directory.deleting = emptyList(); paths.forEach(directory::delete) }, onCancel = { directory.deleting = emptyList() },
        )
    }
}

/** Asks before [paths] are deleted (to the recycle bin where the system has one), naming the unsaved files that go with it. */
@Composable
internal fun DeletePrompt(paths: List<FilePath>, unsaved: List<IdeTab>, onDelete: () -> Unit, onCancel: () -> Unit) = OverWindow {
    val names = unsaved.joinToString { it.title }
    val path = paths.singleOrNull()
    if (path == null) {
        Dialog(
            "Delete {count} items?".loc("count" to paths.size.toString()), "Delete".loc, onDelete, onCancel, deletes = true,
            about = when {
                !hasTrash && unsaved.isEmpty() -> "They are deleted for good, with everything in the directories among them.".loc
                !hasTrash -> "They are deleted for good, with everything in the directories among them and the unsaved changes to {files}.".loc("files" to names)
                unsaved.isEmpty() -> "They go to the recycle bin, with everything in the directories among them.".loc
                else -> "They go to the recycle bin, with everything in the directories among them, and the unsaved changes to {files} are lost.".loc("files" to names)
            },
        )
        return@OverWindow
    }
    val directory = Disk.isDirectory(path)
    Dialog(
        "Delete {file}?".loc("file" to path.name), "Delete".loc, onDelete, onCancel, deletes = true,
        about = when {
            !hasTrash && unsaved.isEmpty() && directory -> "The directory and everything in it are deleted for good.".loc
            !hasTrash && unsaved.isEmpty() -> "It is deleted for good.".loc
            !hasTrash && directory -> "The directory and everything in it are deleted for good, with the unsaved changes to {files}.".loc("files" to names)
            !hasTrash -> "It is deleted for good, with the unsaved changes to {files}.".loc("files" to names)
            unsaved.isEmpty() && directory -> "The directory and everything in it go to the recycle bin.".loc
            unsaved.isEmpty() -> "It goes to the recycle bin.".loc
            directory -> "The directory and everything in it go to the recycle bin, and the unsaved changes to {files} are lost.".loc("files" to names)
            else -> "It goes to the recycle bin, and the unsaved changes to {files} are lost.".loc("files" to names)
        },
    )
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
    if (code != null) {
        ditto.ide.ProjectFindPopup(code.projectFind)
        ditto.ide.FindUsagesPopup(code.documents.usages)
    }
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
