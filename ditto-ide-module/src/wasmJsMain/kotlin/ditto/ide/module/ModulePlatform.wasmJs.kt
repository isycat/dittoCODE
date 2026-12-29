package ditto.ide.module

import toolkit.files.FilePath

internal actual fun documentsDirectory(): FilePath = FilePath.of("/")

internal actual fun systemTrash(path: FilePath): Boolean = false

internal actual val hasTrash: Boolean get() = false

actual object FileClipboard {
    private var held: List<FilePath> = emptyList()

    actual fun copy(paths: List<FilePath>) {
        held = paths
    }

    actual fun paths(): List<FilePath> = held
}
