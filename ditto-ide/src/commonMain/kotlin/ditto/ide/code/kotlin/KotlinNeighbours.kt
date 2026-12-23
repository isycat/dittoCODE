package ditto.ide.code.kotlin

import ditto.ide.Disk
import toolkit.files.FilePath

/**
 * The Kotlin files a file is compiled with, as its place says without a build being read: those of its source set
 * (`src/<set>/kotlin`), a test's with the code it tests, and a platform's with the common code; else those below its `src`; else
 * those beside it. Files not changed since are not read again. Reads the disk: not for the interface's thread.
 */
internal class KotlinNeighbours {
    private class Read(val modified: Long, val text: String)

    private var read = HashMap<FilePath, Read>()

    /** The files [file] is compiled with, without it: those nearest first, up to [limit] characters in all. */
    fun of(file: FilePath, sources: FilePath?, limit: Int = LIMIT): List<K2Source> {
        val beside = file.parent ?: return emptyList()
        val directories = sources?.takeIf(file::startsWith)?.let(::listOf) ?: sourceDirectories(file)
        val found = LinkedHashSet<FilePath>()
        Disk.list(beside).filterTo(found, ::isKotlin)
        for (directory in directories) below(directory, found)
        found -= file
        val now = HashMap<FilePath, Read>()
        val result = ArrayList<K2Source>()
        var length = 0
        for (path in found) {
            // Bytes, so no file too large is read to find that it is.
            if (length + Disk.size(path) > limit) continue
            val modified = Disk.modified(path)
            val held = read[path]?.takeIf { it.modified == modified } ?: Read(modified, Disk.text(path)?.replace("\r\n", "\n") ?: continue)
            now[path] = held
            length += held.text.length
            result += K2Source(path.text, held.text)
        }
        read = now
        return result
    }

    private fun below(directory: FilePath, into: MutableSet<FilePath>) {
        for (path in Disk.list(directory).sorted()) when {
            isKotlin(path) -> into += path
            !path.name.startsWith('.') && path.name != "build" && Disk.isDirectory(path) -> below(path, into)
        }
    }

    private fun isKotlin(path: FilePath) = path.name.endsWith(".kt") && Disk.isFile(path)

    companion object {
        /** More is a second's work at every pause in typing. */
        private const val LIMIT = 1_000_000

        internal fun sourceDirectories(file: FilePath): List<FilePath> {
            val above = generateSequence(file.parent) { it.parent }.toList()
            val at = above.indexOfFirst { it.name == "src" }
            if (at < 0) return emptyList()
            val src = above[at]
            if (at < 2 || above[at - 2].name != "kotlin") return listOf(src)
            val set = above[at - 1].name
            val tests = set == "test" || set.endsWith("Test")
            val sets = buildList {
                add(set)
                if (tests) add(if (set == "test") "main" else set.removeSuffix("Test") + "Main")
                if (set != "main" && set != "test") {
                    if (tests) add("commonTest")
                    add("commonMain")
                }
            }
            return sets.distinct().map { src.resolve("$it/kotlin") }
        }
    }
}
