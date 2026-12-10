package ditto.ide

import androidx.compose.runtime.Composable
import toolkit.files.FilePath
import toolkit.files.filePath

@Composable
internal actual fun rememberFileOpener(): (suspend (title: String, patterns: List<String>, description: String) -> FilePath?)? {
    val dialogs = toolkit.ui.LocalFileDialogs.current
    return { title, patterns, description -> dialogs.openFile(title, null, patterns, description)?.filePath }
}
