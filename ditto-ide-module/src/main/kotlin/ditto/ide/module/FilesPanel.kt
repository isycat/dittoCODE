package ditto.ide.module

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
import com.isycat.editormodule.extension.PanelPlace
import com.isycat.editormodule.extension.PanelSide
import toolkit.text.loc
import toolkit.ui.Button
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.OffScreen
import toolkit.ui.Theme
import toolkit.ui.TitleBar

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
internal fun DeletePrompt(path: java.nio.file.Path, unsaved: List<IdeTab>, onDelete: () -> Unit, onCancel: () -> Unit) {
    toolkit.ui.host.AppDialog(
        onCloseRequest = onCancel, title = "Delete".loc, resizable = false,
        state = androidx.compose.ui.window.rememberDialogState(position = OffScreen.dialogPosition, size = androidx.compose.ui.unit.DpSize(460.dp, 200.dp)),
        onPreviewKeyEvent = { event ->
            when {
                event.type != KeyEventType.KeyDown -> false
                event.key == Key.Enter || event.key == Key.NumPadEnter -> true.also { onDelete() }
                event.key == Key.Escape -> true.also { onCancel() }
                else -> false
            }
        },
    ) {
        toolkit.ui.EditorTheme {
            TitleBar(Theme.colors.panel)
            Column(Modifier.fillMaxSize().background(Theme.colors.panel).padding(18.dp)) {
                Label("Delete {file}?".loc("file" to path.fileName), style = Theme.type.heading)
                Spacer(Modifier.height(8.dp))
                val directory = java.nio.file.Files.isDirectory(path)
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
}

/**
 * What the IDE draws over its host's main window ([com.isycat.editormodule.extension.EditorExtensionHost.layer]), whichever panels
 * show: Find in Files, which the code's keys and the host's menu open, and, in a directory, a build that Gradle could not
 * read said once for each new failure: its files are analysed as the build last was.
 */
@Composable
internal fun IdeLayer(place: PanelPlace) {
    ditto.ide.ProjectFindPopup(IdeCode.of(place.documents).projectFind)
    val directory = IdeDirectory.of(place.documents) ?: return
    LaunchedEffect(directory) {
        var told: String? = null
        // GradleBuilds made before the flow's first snapshot, which cannot read state another thread makes after it (TEST-27).
        val gradle = ditto.ide.gradle.GradleBuilds
        androidx.compose.runtime.snapshotFlow { gradle.revision }.collect {
            val build = ditto.ide.gradle.GradleBuilds.buildOf(directory.dir)
            // Else what the build could not resolve, read with the rest of it: its code is analysed without it.
            val failure = build?.failure?.let { "Gradle could not read the build, so its files are analysed as it last was: ${it.lineSequence().first()}" }
                ?: build?.model?.failures?.firstOrNull()?.let { "Gradle could not resolve all of ${it.lineSequence().first()}" }
            if (failure != null && failure != told) place.documents.log.warning(failure)
            told = failure
        }
    }
}
