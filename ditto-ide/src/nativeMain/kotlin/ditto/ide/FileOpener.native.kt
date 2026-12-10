package ditto.ide

import androidx.compose.runtime.Composable
import toolkit.files.FilePath

// The host has no native file dialog for a module yet (HOST-NATIVE-SERVICES).
@Composable
internal actual fun rememberFileOpener(): (suspend (title: String, patterns: List<String>, description: String) -> FilePath?)? = null
