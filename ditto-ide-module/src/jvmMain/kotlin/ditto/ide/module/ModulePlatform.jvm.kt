package ditto.ide.module

import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.path
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable

internal actual fun documentsDirectory(): FilePath = com.isycat.editormodule.documentsDirectory().filePath

internal actual fun systemTrash(path: FilePath): Boolean {
    val desktop = desktopWithTrash() ?: return false
    return runCatching { desktop.moveToTrash(path.path.toFile()) }.getOrDefault(false)
}

internal actual val hasTrash: Boolean get() = desktopWithTrash() != null

private fun desktopWithTrash(): java.awt.Desktop? =
    runCatching { java.awt.Desktop.getDesktop() }.getOrNull()?.takeIf { it.isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH) }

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
