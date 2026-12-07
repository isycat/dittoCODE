package ditto.ide.module

import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.nio.file.Path

/**
 * The files copied in the file pane, on the system clipboard as a file list, so a file manager pastes them and files it
 * copied paste here. Where the system has no clipboard (a headless machine), the list is kept in the process instead.
 */
object FileClipboard {
    private var held: List<Path> = emptyList()

    private val system get() = if (GraphicsEnvironment.isHeadless()) null else runCatching { Toolkit.getDefaultToolkit().systemClipboard }.getOrNull()

    fun copy(paths: List<Path>) {
        held = paths
        system?.let { clipboard ->
            runCatching {
                clipboard.setContents(object : Transferable {
                    override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
                    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
                    override fun getTransferData(flavor: DataFlavor): Any = paths.map { it.toFile() }
                }, null)
            }
        }
    }

    /** The files copied last, here or in a file manager. */
    fun paths(): List<Path> {
        val clipboard = system ?: return held
        return runCatching {
            if (!clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) return@runCatching emptyList()
            (clipboard.getData(DataFlavor.javaFileListFlavor) as? List<*>).orEmpty().filterIsInstance<java.io.File>().map { it.toPath() }
        }.getOrDefault(held)
    }
}
