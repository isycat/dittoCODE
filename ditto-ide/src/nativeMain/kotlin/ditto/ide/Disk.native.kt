package ditto.ide

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import toolkit.files.FileKind
import toolkit.files.FileProblem
import toolkit.files.copy
import toolkit.files.walk
import toolkit.files.FilePath
import toolkit.files.systemFiles

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
actual object Disk {
    actual fun text(file: FilePath): String? = runBlocking {
        if (systemFiles.kind(file) != FileKind.FILE) null else runCatching { systemFiles.read(file).decodeToString() }.getOrNull()
    }

    actual fun exists(path: FilePath): Boolean = runBlocking { systemFiles.kind(path) != null }

    actual fun isDirectory(path: FilePath): Boolean = runBlocking { systemFiles.kind(path) == FileKind.DIRECTORY }

    actual fun list(directory: FilePath): List<FilePath> = runBlocking {
        if (systemFiles.kind(directory) != FileKind.DIRECTORY) emptyList() else runCatching { systemFiles.entries(directory).map { it.path } }.getOrDefault(emptyList())
    }

    actual fun modified(path: FilePath): Long = runBlocking { runCatching { systemFiles.modified(path) }.getOrNull() ?: 0L }

    actual fun makeDirectories(directory: FilePath) = runBlocking { systemFiles.makeDirectories(directory) }

    actual fun write(file: FilePath, text: String) = runBlocking { systemFiles.write(file, text.encodeToByteArray()) }

    actual fun copy(from: FilePath, to: FilePath) = runBlocking { systemFiles.write(to, systemFiles.read(from)) }

    actual val home: FilePath
        get() = FilePath.of((if (Platform.osFamily == OsFamily.WINDOWS) environment("USERPROFILE") else environment("HOME")) ?: "/")

    actual fun environment(name: String): String? = platform.posix.getenv(name)?.toKString()

    actual val pathSeparator: Char = if (Platform.osFamily == OsFamily.WINDOWS) ';' else ':'

    // The program's own settings are the Java options of the JVM program's launcher it carries ([jvmPart]):
    // where the tools it ships are (`ditto.ide.rustAnalyzer`, `ditto.ide.slangd`), as the JVM program is told them.
    actual fun property(name: String): String? =
        jvmPart.launcherOptions.lastOrNull { it.startsWith("-D$name=") }?.substringAfter('=')

    actual val mac: Boolean = Platform.osFamily == OsFamily.MACOSX
    actual val windows: Boolean = Platform.osFamily == OsFamily.WINDOWS


    actual fun bytes(file: FilePath): ByteArray? = runCatching { read(file) }.getOrNull()

    actual fun read(file: FilePath): ByteArray = runBlocking {
        // Linux and macOS open a directory as a file and read nothing from it.
        if (systemFiles.kind(file) == FileKind.DIRECTORY) throw DiskFailure("$file is a directory")
        try {
            systemFiles.read(file)
        } catch (failure: FileProblem) {
            throw DiskFailure(failure.message, failure)
        }
    }

    // stat, unlike kind, fails where the system cannot look; it does not follow a link, so one to nothing is gone too.
    actual fun gone(path: FilePath): Boolean = !exists(path) && runCatching { toolkit.files.Disk.stat(path).let { it == null || it.kind == null } }.getOrDefault(false)

    actual fun readChunks(file: FilePath, chunkSize: Int, onChunk: (ByteArray, Int) -> Boolean): Boolean {
        if (!isFile(file)) return false
        val cursor = openFileCursor(file.text) ?: return false
        return cursor.use { disk ->
            val buffer = ByteArray(chunkSize.coerceAtLeast(1))
            while (true) {
                val count = disk.read(buffer, 0, buffer.size)
                if (count < 0) return@use false
                if (count == 0) break
                if (!onChunk(buffer, count)) break
            }
            true
        }
    }

    actual fun isFile(path: FilePath): Boolean = runBlocking { systemFiles.kind(path) == FileKind.FILE }

    actual fun size(file: FilePath): Long = runBlocking { runCatching { systemFiles.size(file) }.getOrNull() ?: 0L }

    actual fun holds(file: FilePath, lines: List<String>, separator: String, encoding: TextEncoding): Boolean {
        if (!isFile(file)) return false
        val cursor = openFileCursor(file.text) ?: return false
        return cursor.use { disk ->
            val buf = ByteArray(1 shl 16)
            var pos = 0
            var filled = 0
            var equal = true
            encoding.write({ part ->
                if (!equal) return@write
                var done = 0
                while (done < part.size) {
                    if (pos == filled) {
                        val n = disk.read(buf, 0, buf.size)
                        if (n <= 0) {
                            equal = false
                            return@write
                        }
                        pos = 0
                        filled = n
                    }
                    val avail = minOf(filled - pos, part.size - done)
                    for (i in 0 until avail) {
                        if (buf[pos + i] != part[done + i]) {
                            equal = false
                            return@write
                        }
                    }
                    pos += avail
                    done += avail
                }
            }, lines, separator)
            equal && pos == filled && disk.read(buf, 0, 1) == 0
        }
    }

    actual fun writeWhole(file: FilePath, write: (out: (ByteArray) -> Unit) -> Unit) {
        val parts = ArrayList<ByteArray>()
        write { parts += it }
        val whole = ByteArray(parts.sumOf { it.size })
        var at = 0
        for (part in parts) {
            part.copyInto(whole, at)
            at += part.size
        }
        // The host's write is whole or not at all, through to the file a link names.
        runBlocking {
            try {
                val target = realPath(file)
                if (readOnly(target.text)) throw readOnlyFailure()
                systemFiles.write(target, whole)
            } catch (failure: DiskFailure) {
                throw failure
            } catch (failure: Exception) {
                throw DiskFailure(failure.message, failure)
            }
        }
    }

    actual fun realPath(path: FilePath): FilePath = runBlocking { runCatching { systemFiles.realPath(path) }.getOrDefault(path) }

    actual fun createFile(file: FilePath) = disk {
        if (systemFiles.kind(file) != null) throw DiskFailure("$file is there already")
        systemFiles.write(file, ByteArray(0))
    }

    actual fun createDirectories(directory: FilePath) = disk { systemFiles.makeDirectories(directory) }

    actual fun move(from: FilePath, to: FilePath) = disk {
        val caseOnly = from.parent == to.parent &&
            from.name != to.name &&
            from.name.equals(to.name, ignoreCase = true) &&
            from.parent?.let { parent -> runCatching { systemFiles.entries(parent).none { it.path.name == to.name } }.getOrDefault(false) } == true
        if (!caseOnly && systemFiles.kind(to) != null) throw DiskFailure("$to is there already")
        systemFiles.move(from, to)
    }

    actual fun copyTree(from: FilePath, to: FilePath) = disk {
        if (systemFiles.kind(to) != null) throw DiskFailure("$to is there already")
        when (systemFiles.kind(from)) {
            null -> throw DiskFailure("There is no $from")
            FileKind.FILE -> systemFiles.copy(from, to)
            FileKind.DIRECTORY -> {
                systemFiles.makeDirectories(to)
                for (entry in systemFiles.walk(from)) {
                    val copy = to.resolve(entry.path.relativeTo(from))
                    if (entry.kind == FileKind.DIRECTORY) systemFiles.makeDirectories(copy) else systemFiles.copy(entry.path, copy)
                }
            }
        }
    }

    actual fun deleteTree(path: FilePath) = disk {
        if (systemFiles.kind(path) == FileKind.DIRECTORY) for (entry in systemFiles.walk(path).asReversed()) systemFiles.delete(entry.path)
        systemFiles.delete(path)
    }

    /** Runs [work], its failures as the system said them. */
    private fun disk(work: suspend () -> Unit) = runBlocking {
        try {
            work()
        } catch (failure: DiskFailure) {
            throw failure
        } catch (failure: FileProblem) {
            throw DiskFailure(failure.message, failure)
        }
    }
}

/**
 * Whether the file at [path] is there and the person may not write it, or no one may, as `chmod a-w` says (an
 * administrator may write that too, unasked) and Windows' read-only attribute.
 */
internal expect fun readOnly(path: String): Boolean

internal interface FileCursor : AutoCloseable {
    /** Reads up to [length] bytes into [into] at [offset]; returns 0 on EOF, -1 on error. */
    fun read(into: ByteArray, offset: Int, length: Int): Int
}

/** Opens the regular file at [path] for streaming reads; returns null if opening fails. */
internal expect fun openFileCursor(path: String): FileCursor?
