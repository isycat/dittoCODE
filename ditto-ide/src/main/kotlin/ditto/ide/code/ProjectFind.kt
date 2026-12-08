package ditto.ide.code

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.name

/**
 * Searching every text file of a project for a [FindQuery], as IntelliJ's Find in Files searches a project: its own
 * files, not what tools make or keep (build output, Gradle's and Git's directories, moonshine's caches), each file's
 * unsaved text where it is open, those a file mask names where one is given.
 */
object ProjectFind {
    /** The most matches listed at once, as IntelliJ's popup lists a first lot. */
    const val LIMIT = 2_000

    /** The largest file searched, as the code editor's largest. */
    const val MAX_BYTES = 8L shl 20

    /** One match: in [file], from [start] to [end] of its text, on [line] (from 0) at [column], with its line's [lineText]. */
    class Hit(val file: Path, val start: Int, val end: Int, val line: Int, val column: Int, val lineText: String)

    /** What a search found: its [hits] in the order of the files and their text, of [files] files; [more] past the limit. */
    class Result(val hits: List<Hit>, val files: Int, val more: Boolean = false, val error: String? = null) {
        companion object {
            val NONE = Result(emptyList(), 0)
        }
    }

    /** Directories no project search looks in: what build tools, version control and moonshine itself keep. */
    private val SKIPPED by lazy { setOf(".git", ".gradle", ".idea", ".kotlin", ".${toolkit.files.Product.id}", "build", "out", "node_modules") }

    /** [root]'s files to search, in path order. */
    fun files(root: Path): List<Path> {
        val out = ArrayList<Path>()
        if (!Files.isDirectory(root)) return out
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                if (dir != root && dir.name in SKIPPED) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile && attrs.size() <= MAX_BYTES) out.add(file)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult = FileVisitResult.CONTINUE
        })
        out.sortBy { root.relativize(it).joinToString("/") }
        return out
    }

    /**
     * Whether a file named [name] passes [mask], IntelliJ's file mask: patterns split by commas, `*` and `?` as in file
     * names, a `!` before one to leave its files out; an empty mask passes every file.
     */
    fun masked(mask: String, name: String): Boolean {
        val patterns = mask.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (patterns.isEmpty()) return true
        val (out, `in`) = patterns.partition { it.startsWith("!") }
        if (out.any { glob(it.substring(1)).matches(name) }) return false
        return `in`.isEmpty() || `in`.any { glob(it).matches(name) }
    }

    private fun glob(pattern: String): Regex =
        Regex(pattern.split('*').joinToString(".*") { part -> part.split('?').joinToString(".") { Regex.escape(it) } }, RegexOption.IGNORE_CASE)

    /**
     * Searches [root]'s files (those passing [mask]) for [query], reading each from disk unless [open] holds its
     * unsaved text; [decode] reads a file's bytes as text, null where they are not text.
     */
    suspend fun search(root: Path, query: FindQuery, mask: String, open: Map<Path, String>, decode: (ByteArray) -> String?): Result {
        if (query.text.isEmpty()) return Result.NONE
        try {
            CodeFind.pattern(query)
        } catch (failure: java.util.regex.PatternSyntaxException) {
            return Result(emptyList(), 0, error = failure.description)
        }
        val hits = ArrayList<Hit>()
        var fileCount = 0
        val opened = open.mapKeys { it.key.toAbsolutePath().normalize() }
        for (file in files(root)) {
            currentCoroutineContext().ensureActive()
            if (!masked(mask, file.name)) continue
            val text = opened[file.toAbsolutePath().normalize()] ?: runCatching { Files.readAllBytes(file) }.getOrNull()?.let(decode) ?: continue
            val found = CodeFind.search(text, query)
            if (found.size == 0) continue
            fileCount++
            var line = 0
            var lineStart = 0
            for (i in 0 until found.size) {
                val start = found.starts[i]
                // Lines counted on from the last match's.
                while (true) {
                    val next = text.indexOf('\n', lineStart)
                    if (next < 0 || next >= start) break
                    line++
                    lineStart = next + 1
                }
                val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
                hits += Hit(file, start, found.ends[i], line, start - lineStart, text.substring(lineStart, lineEnd).trimEnd('\r'))
                if (hits.size == LIMIT) return Result(hits, fileCount, more = true)
            }
        }
        return Result(hits, fileCount)
    }
}
