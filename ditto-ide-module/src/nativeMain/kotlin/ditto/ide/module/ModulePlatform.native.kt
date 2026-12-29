package ditto.ide.module

import toolkit.files.FilePath

internal actual fun documentsDirectory(): FilePath = toolkit.shell.documentsDirectory()

// The system's recycle bin through the host (Windows' shell, GIO's trash, Finder's): false leaves the file where it is.
internal actual fun systemTrash(path: FilePath): Boolean = toolkit.shell.moveToTrash(path)

internal actual val hasTrash: Boolean get() = true
