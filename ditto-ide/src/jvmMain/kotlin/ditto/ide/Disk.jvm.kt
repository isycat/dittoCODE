package ditto.ide

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.path

internal actual object Disk {
    actual fun text(file: FilePath): String? = file.path.takeIf { it.isRegularFile() }?.let { runCatching { it.readText() }.getOrNull() }

    actual fun exists(path: FilePath): Boolean = path.path.exists()

    actual fun isDirectory(path: FilePath): Boolean = path.path.isDirectory()

    actual fun list(directory: FilePath): List<FilePath> =
        directory.path.takeIf { it.isDirectory() }?.let { dir -> runCatching { dir.listDirectoryEntries().map { it.filePath } }.getOrNull() }.orEmpty()

    actual fun modified(path: FilePath): Long = runCatching { Files.getLastModifiedTime(path.path).toMillis() }.getOrDefault(0L)

    actual fun makeDirectories(directory: FilePath) {
        Files.createDirectories(directory.path)
    }

    actual fun copy(from: FilePath, to: FilePath) {
        Files.copy(from.path, to.path, StandardCopyOption.REPLACE_EXISTING)
    }

    actual val home: FilePath get() = java.nio.file.Path.of(System.getProperty("user.home")).filePath

    actual fun environment(name: String): String? = System.getenv(name)

    actual val pathSeparator: Char = java.io.File.pathSeparatorChar

    actual fun property(name: String): String? = System.getProperty(name)

    actual val mac: Boolean = System.getProperty("os.name").startsWith("Mac")
    actual val windows: Boolean = System.getProperty("os.name").startsWith("Windows")
}
