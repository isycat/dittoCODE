package ditto.ide

import androidx.compose.runtime.Composable
import toolkit.files.FilePath

@Composable
internal actual fun rememberThemeFileOpener(): suspend (title: String, patterns: List<String>, description: String) -> FilePath? {
    val files = toolkit.ui.LocalFileDialogs.current
    return { title, patterns, description -> files.openFile(title, null, patterns, description) }
}
