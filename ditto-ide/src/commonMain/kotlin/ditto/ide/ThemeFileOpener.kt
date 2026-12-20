package ditto.ide

import androidx.compose.runtime.Composable
import toolkit.files.FilePath

@Composable
internal expect fun rememberThemeFileOpener(): suspend (title: String, patterns: List<String>, description: String) -> FilePath?
