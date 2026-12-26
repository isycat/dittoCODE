package ditto.ide.module

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import toolkit.files.FilePath

internal actual fun documentsDirectory(): FilePath = toolkit.shell.documentsDirectory()

// The system's recycle bin through the host (Windows' shell, GIO's trash, Finder's): false leaves the file where it is.
internal actual fun systemTrash(path: FilePath): Boolean = toolkit.shell.moveToTrash(path)

@Composable
internal actual fun ModuleDialog(title: String, onClose: () -> Unit, onPreviewKey: (KeyEvent) -> Boolean, content: @Composable (Modifier) -> Unit) =
    LayerDialog(title, onClose, onPreviewKey, content)
