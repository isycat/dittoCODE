package ditto.ide.code

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import toolkit.files.FileKind
import toolkit.files.FilePath
import toolkit.files.FileProblem
import toolkit.files.FileStore
import toolkit.files.systemFiles
import toolkit.files.walk

/**
 * Searching every text file of a project for a [FindQuery], as IntelliJ's Find in Files searches a project: its own
 * files, not what tools make or keep (build output, Gradle's and Git's directories, the IDE's caches), each file's
 * unsaved text where it is open, those a file mask names where one is given.
 */
object ProjectFind {
    /** The most matches listed at once, as IntelliJ's popup lists a first lot. */
    const val LIMIT = 2_000

    /** The largest file searched, as the code editor's largest. */
    const val MAX_BYTES = 8L shl 20

    /** One match: in [file], from [start] to [end] of its text, on [line] (from 0) at [column], with its line's [lineText]. */
    class Hit(val file: FilePath, val start: Int, val end: Int, val line: Int, val column: Int, val lineText: String)

    /** What a search found: its [hits] in the order of the files and their text, of [files] files; [more] past the limit. */
    class Result(val hits: List<Hit>, val files: Int, val more: Boolean = false, val error: String? = null) {
        companion object {
            val NONE = Result(emptyList(), 0)
        }
    }

    /** Directories no project search looks in: what build tools, version control and the IDE itself keep. */
    private val SKIPPED by lazy { setOf(".git", ".gradle", ".idea", ".kotlin", ".${ditto.ide.EditorSettings.productId}", "build", "out", "node_modules") }

    /** [root]'s files to search, in path order. */
    suspend fun files(root: FilePath, store: FileStore = systemFiles): List<FilePath> {
        if (store.kind(root) != FileKind.DIRECTORY) return emptyList()
        val entries = try {
            store.walk(root) { it.path.name !in SKIPPED }
        } catch (_: FileProblem) {
            return emptyList()
        }
        return entries.filter { it.kind == FileKind.FILE && it.size <= MAX_BYTES }.map { it.path }.sortedBy { it.relativeTo(root) }
    }

    /**
     * Whether a file named [name] passes [mask], IntelliJ's file mask: patterns split by commas, `*` and `?` as in file
     * names, a `!` before one to leave its files out; an empty mask passes every file.
     */
    fun masked(mask: String, name: String): Boolean = maskMatcher(mask)(name)

    /** Compiles [mask] once into a reusable file-name predicate so multi-file searches do not recompile globs per file. */
    private fun maskMatcher(mask: String): (String) -> Boolean {
        if (mask.isBlank()) return { true }
        val patterns = mask.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (patterns.isEmpty()) return { true }
        val (out, `in`) = patterns.partition { it.startsWith("!") }
        val excluded = out.map { glob(it.substring(1)) }
        val included = `in`.map(::glob)
        return { name ->
            excluded.none { it.matches(name) } && (included.isEmpty() || included.any { it.matches(name) })
        }
    }

    private fun glob(pattern: String): Regex =
        Regex(pattern.split('*').joinToString(".*") { part -> part.split('?').joinToString(".") { Regex.escape(it) } }, RegexOption.IGNORE_CASE)

    /**
     * Searches [root]'s files (those passing [mask]) for [query], reading each from disk unless [open] holds its
     * unsaved text; [decode] reads a file's bytes as text, null where they are not text.
     */
    suspend fun search(root: FilePath, query: FindQuery, mask: String, open: Map<FilePath, String>, store: FileStore = systemFiles, decode: (ByteArray) -> String?): Result {
        if (query.text.isEmpty()) return Result.NONE
        val literal = CodeFind.isLiteralFast(query)
        val pattern = if (literal) null else try {
            CodeFind.pattern(query) ?: return Result.NONE
        } catch (failure: FindSyntaxException) {
            return Result(emptyList(), 0, error = failure.description)
        }
        val passesMask = maskMatcher(mask)
        val hits = ArrayList<Hit>()
        var fileCount = 0
        for (file in files(root, store)) {
            currentCoroutineContext().ensureActive()
            if (!passesMask(file.name)) continue
            val text = open[file] ?: try {
                store.read(file)
            } catch (_: FileProblem) {
                null
            }?.let(decode) ?: continue
            val remaining = LIMIT - hits.size
            val found = if (literal) CodeFind.searchLiteral(text, query, limit = remaining) else CodeFind.search(text, query, pattern!!, limit = remaining)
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
