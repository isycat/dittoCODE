package ditto.ide.module

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import toolkit.files.FilePath
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.Theme

internal actual fun documentsDirectory(): FilePath = toolkit.shell.documentsDirectory()

// The host has no native recycle bin yet (IDE-NATIVE-START-c gaps): deleting is for good.
internal actual fun systemTrash(path: FilePath): Boolean = false

internal actual val productId: String get() = toolkit.files.Product.id

// The host's FileVisibility and GitIgnore are JVM-only until they are common (IDE-NATIVE-START-c gaps): every file shows.
internal actual class TreeVisibility actual constructor(dir: FilePath) {
    actual val choice: Any get() = Unit

    actual fun within(within: FilePath): (name: String, directory: Boolean) -> Boolean = { _, _ -> true }

    @Composable
    actual fun Menu(modifier: Modifier) = Unit
}

// A native program has one window: the dialog is a layer of it, as the host frame's own (LayerWindows).
@Composable
internal actual fun ModuleDialog(title: String, onClose: () -> Unit, onPreviewKey: (KeyEvent) -> Boolean, content: @Composable (Modifier) -> Unit) {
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

// The host reads no file list from the system clipboard natively yet (IDE-NATIVE-START-c gaps): kept in the process.
actual object FileClipboard {
    private var held: List<FilePath> = emptyList()

    actual fun copy(paths: List<FilePath>) {
        held = paths
    }

    actual fun paths(): List<FilePath> = held
}
