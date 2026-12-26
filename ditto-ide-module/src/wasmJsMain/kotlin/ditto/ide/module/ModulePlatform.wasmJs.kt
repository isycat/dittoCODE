package ditto.ide.module

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import toolkit.files.FilePath

internal actual fun documentsDirectory(): FilePath = FilePath.of("/")

internal actual fun systemTrash(path: FilePath): Boolean = false

@Composable
internal actual fun ModuleDialog(title: String, onClose: () -> Unit, onPreviewKey: (KeyEvent) -> Boolean, content: @Composable (Modifier) -> Unit) =
    LayerDialog(title, onClose, onPreviewKey, content)

actual object FileClipboard {
    private var held: List<FilePath> = emptyList()

    actual fun copy(paths: List<FilePath>) {
        held = paths
    }

    actual fun paths(): List<FilePath> = held
}
