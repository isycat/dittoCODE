package ditto.ide

import toolkit.files.FileKind
import toolkit.files.FileProblem
import toolkit.files.FilePath

/** A page's files ([PageFiles]): held in its memory, so read on the calling thread, and written behind to the browser's. */
actual object Disk {
    actual fun text(file: FilePath): String? = PageFiles.bytesNow(file)?.let { runCatching { it.decodeToString() }.getOrNull() }
    actual fun exists(path: FilePath): Boolean = PageFiles.kindNow(path) != null
    actual fun isDirectory(path: FilePath): Boolean = PageFiles.kindNow(path) == FileKind.DIRECTORY
    actual fun list(directory: FilePath): List<FilePath> = PageFiles.entriesNow(directory).map { it.path }
    actual fun modified(path: FilePath): Long = PageFiles.modifiedNow(path) ?: 0L
    actual fun makeDirectories(directory: FilePath) = disk { PageFiles.makeDirectoriesNow(directory) }
    actual fun write(file: FilePath, text: String) = disk { PageFiles.writeNow(file, text.encodeToByteArray()) }
    actual fun copy(from: FilePath, to: FilePath) = disk { PageFiles.writeNow(to, PageFiles.bytesNow(from) ?: throw DiskFailure("There is no $from")) }

    /** The origin's files have no person's own directory: their root. */
    actual val home: FilePath = FilePath.of("/")
    actual fun environment(name: String): String? = null
    actual val pathSeparator: Char = ':'
    actual fun property(name: String): String? = null
    /** The page's keys are its system's, as its keymap reads them. */
    actual val mac: Boolean = navigatorPlatform().startsWith("Mac")
    actual val windows: Boolean = false
    actual fun bytes(file: FilePath): ByteArray? = PageFiles.bytesNow(file)
    actual fun read(file: FilePath): ByteArray = PageFiles.bytesNow(file) ?: throw DiskFailure("There is no $file")
    actual fun gone(path: FilePath): Boolean = !exists(path)

    actual fun readChunks(file: FilePath, chunkSize: Int, onChunk: (ByteArray, Int) -> Boolean): Boolean {
        val data = PageFiles.bytesNow(file) ?: return false
        if (data.isEmpty()) return true
        val step = chunkSize.coerceAtLeast(1)
        if (data.size <= step) {
            onChunk(data, data.size)
            return true
        }
        val buffer = ByteArray(step)
        var offset = 0
        while (offset < data.size) {
            val count = minOf(step, data.size - offset)
            data.copyInto(buffer, 0, offset, offset + count)
            if (!onChunk(buffer, count)) break
            offset += count
        }
        return true
    }
    actual fun isFile(path: FilePath): Boolean = PageFiles.kindNow(path) == FileKind.FILE
    actual fun size(file: FilePath): Long = PageFiles.bytesNow(file)?.size?.toLong() ?: 0L

    actual fun holds(file: FilePath, lines: List<String>, separator: String, encoding: TextEncoding): Boolean {
        val disk = bytes(file) ?: return false
        var at = 0
        var equal = true
        encoding.write({ part ->
            if (equal) {
                if (at + part.size > disk.size) equal = false
                else for (i in part.indices) if (disk[at + i] != part[i]) { equal = false; break }
                at += part.size
            }
        }, lines, separator)
        return equal && at == disk.size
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
        disk { PageFiles.writeNow(file, whole) }
    }

    actual fun realPath(path: FilePath): FilePath = path

    actual fun createFile(file: FilePath) = disk {
        if (exists(file)) throw DiskFailure("$file is there already")
        PageFiles.writeNow(file, ByteArray(0))
    }

    actual fun createDirectories(directory: FilePath) = disk { PageFiles.makeDirectoriesNow(directory) }

    actual fun move(from: FilePath, to: FilePath) = disk {
        if (exists(to)) throw DiskFailure("$to is there already")
        PageFiles.moveNow(from, to)
    }

    actual fun copyTree(from: FilePath, to: FilePath) = disk {
        if (exists(to)) throw DiskFailure("$to is there already")
        fun copy(from: FilePath, to: FilePath) {
            when (PageFiles.kindNow(from)) {
                null -> throw DiskFailure("There is no $from")
                FileKind.FILE -> PageFiles.writeNow(to, PageFiles.bytesNow(from)!!)
                FileKind.DIRECTORY -> {
                    PageFiles.makeDirectoriesNow(to)
                    for (entry in PageFiles.entriesNow(from)) copy(entry.path, to.resolve(entry.path.name))
                }
            }
        }
        copy(from, to)
    }

    actual fun deleteTree(path: FilePath) = disk {
        fun delete(path: FilePath) {
            for (entry in PageFiles.entriesNow(path)) delete(entry.path)
            PageFiles.deleteNow(path)
        }
        delete(path)
    }

    /** Runs [work], its failures as the files said them. */
    private fun disk(work: () -> Unit) {
        try {
            work()
        } catch (failure: FileProblem) {
            throw DiskFailure(failure.message, failure)
        }
    }
}

private fun navigatorPlatform(): String = js("globalThis.navigator ? globalThis.navigator.platform : ''")
