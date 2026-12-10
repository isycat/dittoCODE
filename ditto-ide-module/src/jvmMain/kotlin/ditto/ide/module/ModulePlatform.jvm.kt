package ditto.ide.module

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.dp
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.path
import toolkit.ui.OffScreen
import toolkit.ui.Theme
import toolkit.ui.TitleBar
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable

internal actual fun documentsDirectory(): FilePath = com.isycat.editormodule.documentsDirectory().filePath

internal actual fun systemTrash(path: FilePath): Boolean {
    val desktop = runCatching { java.awt.Desktop.getDesktop() }.getOrNull() ?: return false
    return desktop.isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH) && runCatching { desktop.moveToTrash(path.path.toFile()) }.getOrDefault(false)
}

internal actual val productId: String get() = toolkit.files.Product.id

internal actual class TreeVisibility actual constructor(dir: FilePath) {
    private val visibility = toolkit.ui.FileVisibility.shared
    private val ignore = toolkit.files.GitIgnore.of(dir.path)

    actual val choice: Any get() = visibility.dotfiles to visibility.ignored

    actual fun within(within: FilePath): (name: String, directory: Boolean) -> Boolean = visibility.filter(ignore).within(within.path)

    @Composable
    actual fun Menu(modifier: Modifier) = toolkit.ui.FileVisibilityMenu(visibility, modifier)
}

@Composable
internal actual fun ModuleDialog(title: String, onClose: () -> Unit, onPreviewKey: (KeyEvent) -> Boolean, content: @Composable (Modifier) -> Unit) {
    toolkit.ui.host.AppDialog(
        onCloseRequest = onClose, title = title, resizable = false,
        state = androidx.compose.ui.window.rememberDialogState(position = OffScreen.dialogPosition, size = androidx.compose.ui.unit.DpSize(460.dp, 200.dp)),
        onPreviewKeyEvent = onPreviewKey,
    ) {
        toolkit.ui.EditorTheme {
            TitleBar(Theme.colors.panel)
            content(Modifier.fillMaxSize().background(Theme.colors.panel))
        }
    }
}

actual object FileClipboard {
    private var held: List<FilePath> = emptyList()

    private val system get() = if (GraphicsEnvironment.isHeadless()) null else runCatching { Toolkit.getDefaultToolkit().systemClipboard }.getOrNull()

    actual fun copy(paths: List<FilePath>) {
        held = paths
        system?.let { clipboard ->
            runCatching {
                clipboard.setContents(object : Transferable {
                    override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
                    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
                    override fun getTransferData(flavor: DataFlavor): Any = paths.map { it.path.toFile() }
                }, null)
            }
        }
    }

    actual fun paths(): List<FilePath> {
        val clipboard = system ?: return held
        return runCatching {
            if (!clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) return@runCatching emptyList()
            (clipboard.getData(DataFlavor.javaFileListFlavor) as? List<*>).orEmpty().filterIsInstance<java.io.File>().map { it.toPath().filePath }
        }.getOrDefault(held)
    }
}
