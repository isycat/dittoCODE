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
import toolkit.text.loc

actual object Disk {
    actual fun text(file: FilePath): String? = file.path.takeIf { it.isRegularFile() }?.let { runCatching { it.readText() }.getOrNull() }

    actual fun exists(path: FilePath): Boolean = path.path.exists()

    actual fun isDirectory(path: FilePath): Boolean = path.path.isDirectory()

    actual fun list(directory: FilePath): List<FilePath> =
        directory.path.takeIf { it.isDirectory() }?.let { dir -> runCatching { dir.listDirectoryEntries().map { it.filePath } }.getOrNull() }.orEmpty()

    actual fun modified(path: FilePath): Long = runCatching { Files.getLastModifiedTime(path.path).toMillis() }.getOrDefault(0L)

    actual fun makeDirectories(directory: FilePath) {
        Files.createDirectories(directory.path)
    }

    actual fun write(file: FilePath, text: String) {
        Files.writeString(file.path, text)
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


    actual fun bytes(file: FilePath): ByteArray? = runCatching { Files.readAllBytes(file.path) }.getOrNull()

    actual fun read(file: FilePath): ByteArray = try {
        Files.readAllBytes(file.path)
    } catch (failure: java.io.IOException) {
        throw DiskFailure(why(failure), failure)
    }

    actual fun gone(path: FilePath): Boolean = Files.notExists(path.path)

    actual fun readChunks(file: FilePath, chunkSize: Int, onChunk: (ByteArray, Int) -> Boolean): Boolean {
        val path = file.path
        if (!path.isRegularFile()) return false
        return try {
            Files.newInputStream(path).use { input ->
                val buffer = ByteArray(chunkSize.coerceAtLeast(1))
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0 && !onChunk(buffer, count)) break
                }
                true
            }
        } catch (_: java.io.IOException) {
            false
        }
    }

    actual fun isFile(path: FilePath): Boolean = path.path.isRegularFile()

    actual fun size(file: FilePath): Long = runCatching { Files.size(file.path) }.getOrDefault(0L)

    actual fun holds(file: FilePath, lines: List<String>, separator: String, encoding: TextEncoding): Boolean = try {
        Files.newInputStream(file.path).buffered(1 shl 16).use { disk ->
            val same = SameBytes(disk)
            encoding.write({ same.write(it) }, lines, separator)
            same.equal && disk.read() < 0
        }
    } catch (_: java.io.IOException) {
        false
    }

    /** An output that compares what is written to it with [disk], byte by byte, from where it stands. */
    private class SameBytes(private val disk: java.io.InputStream) : java.io.OutputStream() {
        var equal = true
            private set
        private val read = ByteArray(1 shl 16)

        override fun write(b: Int) {
            if (equal && disk.read() != (b and 0xFF)) equal = false
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (!equal) return
            var done = 0
            while (done < len) {
                val n = disk.readNBytes(read, 0, minOf(read.size, len - done))
                if (n <= 0 || !java.util.Arrays.equals(read, 0, n, b, off + done, off + done + n)) {
                    equal = false
                    return
                }
                done += n
            }
        }
    }

    actual fun writeWhole(file: FilePath, write: (out: (ByteArray) -> Unit) -> Unit) {
        try {
            val path = file.path
            val target = if (Files.isSymbolicLink(path)) path.toRealPath() else path.toAbsolutePath()
            if (Files.exists(target) && readOnly(target)) throw readOnlyFailure()
            val temp = Files.createTempFile(target.parent, ".${target.fileName}.", ".saving")
            try {
                java.io.BufferedOutputStream(Files.newOutputStream(temp), 1 shl 16).use { out -> write { out.write(it) } }
                if (target.fileSystem.supportedFileAttributeViews().contains("posix") && Files.exists(target)) {
                    Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target))
                }
                toolkit.files.AtomicFiles.replace(temp, target)
            } finally {
                Files.deleteIfExists(temp)
            }
        } catch (failure: java.io.IOException) {
            throw DiskFailure(why(failure), failure)
        }
    }

    /** Why [failure] came, as the system said: Java's message for a refused file is its path alone. */
    private fun why(failure: java.io.IOException): String = when (failure) {
        is java.nio.file.AccessDeniedException -> "access is denied".loc
        is java.nio.file.FileSystemException -> failure.reason ?: failure.message
        else -> failure.message
    } ?: failure::class.java.simpleName

    /** Whether the person may not write [file], or no one may, as `chmod a-w` says: an administrator may write that too, unasked. */
    private fun readOnly(file: java.nio.file.Path): Boolean = !Files.isWritable(file) ||
        "posix" in file.fileSystem.supportedFileAttributeViews() && Files.getPosixFilePermissions(file).none { it in WRITES }

    private val WRITES = setOf(java.nio.file.attribute.PosixFilePermission.OWNER_WRITE, java.nio.file.attribute.PosixFilePermission.GROUP_WRITE, java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE)

    actual fun realPath(path: FilePath): FilePath = try {
        path.path.toRealPath().filePath
    } catch (_: java.io.IOException) {
        path
    }

    actual fun createFile(file: FilePath) = disk { Files.createFile(file.path) }

    actual fun createDirectories(directory: FilePath) = disk { Files.createDirectories(directory.path) }

    actual fun move(from: FilePath, to: FilePath) = disk {
        val src = from.path
        val dst = to.path
        val caseOnly = from.parent == to.parent &&
            from.name != to.name &&
            from.name.equals(to.name, ignoreCase = true) &&
            Files.exists(src) &&
            Files.exists(dst) &&
            Files.isSameFile(src, dst)
        if (caseOnly) {
            // Files.move returns without renaming when source and target resolve to the same file on case-insensitive volumes.
            if (!src.toFile().renameTo(dst.toFile())) throw java.io.IOException("Could not rename $from to $to")
        } else {
            Files.move(src, dst)
        }
    }

    actual fun copyTree(from: FilePath, to: FilePath) = disk { from.path.toFile().copyRecursively(to.path.toFile(), overwrite = false) }

    actual fun deleteTree(path: FilePath) = disk { path.path.toFile().walkBottomUp().forEach { Files.delete(it.toPath()) } }

    /** Runs [work], its failures as the system said them. */
    private inline fun disk(work: () -> Any?) {
        try {
            work()
        } catch (failure: java.io.IOException) {
            throw DiskFailure(failure.message ?: failure::class.simpleName, failure)
        }
    }
}
