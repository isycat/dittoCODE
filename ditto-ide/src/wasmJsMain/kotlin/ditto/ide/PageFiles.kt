package ditto.ide

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import toolkit.files.Appending
import toolkit.files.BrowserFileStore
import toolkit.files.FileEntry
import toolkit.files.FileKind
import toolkit.files.FilePath
import toolkit.files.FileProblem
import toolkit.files.FileStore

/**
 * A page's files, as the editors read them: on the calling thread ([Disk]), which a browser's own files never answer on.
 * So the page holds them all in its memory, read from the store [behind] it once as it starts ([load]), and each change
 * is made here at once and written behind in the order it came. A program on the host gives the host these same files
 * (they are a [FileStore]), so that what the host writes, the editors read. A log appended to ([appending]) goes
 * straight behind: nothing here reads one.
 */
object PageFiles : FileStore {
    /** The store these files are kept in across visits: the origin's own. */
    var behind: FileStore = BrowserFileStore

    /** Told each change that could not be written behind, as the store said it; the change stays in the page. */
    var failed: (String) -> Unit = {}

    private class Directory(val entries: MutableMap<String, Any> = LinkedHashMap())
    /** A file's bytes, or null with its [size] where the page holds none of them (see [take]). */
    private class File(var bytes: ByteArray?, var modified: Long, val unread: Long = 0) {
        val size: Long get() = bytes?.size?.toLong() ?: unread
    }

    /** How many times a file here changed: what looks through them all looks again only where this moved. */
    var revision = 0L
        private set

    private val root = Directory()
    private val writing = CoroutineScope(Dispatchers.Main)
    private var last: Deferred<Unit>? = null

    /** Reads every file [behind] into the page, the files of [skipped] directories apart (their logs, their work files). */
    suspend fun load(skipped: (FilePath) -> Boolean = { false }) {
        suspend fun read(at: FilePath, into: Directory) {
            for (entry in behind.entries(at)) {
                if (entry.kind == FileKind.DIRECTORY) {
                    val directory = Directory().also { into.entries[entry.path.name] = it }
                    if (!skipped(entry.path)) read(entry.path, directory)
                } else {
                    into.entries[entry.path.name] = File(behind.read(entry.path), entry.modified)
                }
            }
        }
        root.entries.clear()
        read(ROOT, root)
        revision++
    }

    /**
     * Reads the directory [at] behind into the page: a directory of the person's computer, as it is now. Called again it
     * reads only what changed since (by a file's time and size), so what another program wrote there is seen. Of its
     * `.git` it reads only what says which files git ignores, and none of the browser's half written files (`.crswap`);
     * a file past [LARGEST], or past [MOST] in all,
     * is listed and cannot be read: a page's memory holds no more.
     */
    suspend fun take(at: FilePath) {
        last?.join()
        var held = 0L
        suspend fun read(from: FilePath, before: Directory?, only: Set<String>? = null): Directory {
            val now = Directory()
            for (entry in behind.entries(from)) {
                val name = entry.path.name
                if (only != null && name !in only || name.endsWith(".crswap")) continue
                val was = before?.entries?.get(name)
                now.entries[name] = when {
                    entry.kind == FileKind.DIRECTORY -> read(
                        entry.path, was as? Directory,
                        when {
                            only != null -> GIT_INFO
                            name == ".git" -> GIT
                            else -> null
                        },
                    )
                    was is File && was.modified == entry.modified && was.bytes?.size?.toLong() == entry.size -> was.also { held += entry.size }
                    entry.size > LARGEST || held + entry.size > MOST -> File(null, entry.modified, entry.size)
                    else -> File(behind.read(entry.path), entry.modified).also { held += entry.size }
                }
            }
            return now
        }
        // What the page writes while this reads is newer than what was read of it: then it is read once more.
        while (true) {
            val before = last
            held = 0
            val read = read(at, find(at) as? Directory)
            if (last === before) {
                directories(at.parent ?: ROOT).entries[at.name] = read
                revision++
                break
            }
            last?.join()
        }
        taken += at
    }

    /** Holds [bytes] as [file] for this visit only: a copy of a file the person gave the page, which no store keeps. */
    fun lend(file: FilePath, bytes: ByteArray) {
        directories(file.parent ?: ROOT).entries[file.name] = File(bytes, now().toLong())
        revision++
    }

    /** Has [directory], one a [take] may read later, listed as a directory with nothing in it yet. */
    fun expect(directory: FilePath) {
        directories(directory)
    }

    /** The directories [take] has read, each read again by a later [take]. */
    val taken: MutableSet<FilePath> = LinkedHashSet()

    private fun find(path: FilePath): Any? {
        var at: Any = root
        for (name in path.names) at = (at as? Directory)?.entries?.get(name) ?: return null
        return at
    }

    private fun directories(directory: FilePath): Directory {
        var at = root
        for (name in directory.names) {
            at = when (val held = at.entries[name]) {
                null -> Directory().also { at.entries[name] = it }
                is Directory -> held
                else -> throw FileProblem("$directory can't be made: a file is in its way")
            }
        }
        return at
    }

    /** Runs [work] behind, after every change before it; a failure is told to [failed] and to whoever awaits it. */
    private fun later(work: suspend () -> Unit): Deferred<Unit> {
        val before = last
        return writing.async {
            before?.join()
            try {
                work()
            } catch (failure: FileProblem) {
                failed(failure.message ?: "A file could not be written")
                throw failure
            }
        }.also { last = it }
    }

    /** Every change made so far written behind. */
    suspend fun written() {
        last?.join()
    }

    // What the editors call, answered at once.

    fun kindNow(path: FilePath): FileKind? = when (find(path)) {
        null -> null
        is Directory -> FileKind.DIRECTORY
        else -> FileKind.FILE
    }

    fun bytesNow(file: FilePath): ByteArray? = (find(file) as? File)?.bytes

    fun modifiedNow(path: FilePath): Long? = (find(path) as? File)?.modified

    fun entriesNow(directory: FilePath): List<FileEntry> = (find(directory) as? Directory)?.entries.orEmpty().map { (name, held) ->
        val path = directory.resolve(name)
        if (held is File) FileEntry(path, FileKind.FILE, held.size, held.modified) else FileEntry(path, FileKind.DIRECTORY, 0, 0)
    }

    fun writeNow(file: FilePath, bytes: ByteArray): Deferred<Unit> {
        if (find(file) is Directory) throw FileProblem("$file can't be written: it is a directory")
        directories(file.parent ?: ROOT).entries[file.name] = File(bytes, now().toLong())
        revision++
        return later { behind.write(file, bytes) }
    }

    fun makeDirectoriesNow(directory: FilePath): Deferred<Unit> {
        directories(directory)
        return later { behind.makeDirectories(directory) }
    }

    fun deleteNow(path: FilePath): Deferred<Unit>? {
        if (path.names.isEmpty()) return null
        val parent = find(path.parent ?: ROOT) as? Directory ?: return null
        parent.entries.remove(path.name) ?: return null
        revision++
        return later { behind.delete(path) }
    }

    fun moveNow(from: FilePath, to: FilePath): Deferred<Unit> {
        val parent = find(from.parent ?: ROOT) as? Directory
        val moved = parent?.entries?.get(from.name) ?: throw FileProblem("There is no $from")
        if (to.startsWith(from) && to != from) throw FileProblem("$from can't be moved into itself")
        val target = directories(to.parent ?: ROOT)
        parent.entries.remove(from.name)
        target.entries[to.name] = moved
        revision++
        return later {
            // The store moves onto nothing: what was there goes first, as a move replaces it.
            if (behind.kind(to) != null) behind.delete(to)
            behind.move(from, to)
        }
    }

    // What the host calls: the same files, each change answered once it is written behind.

    override suspend fun read(file: FilePath): ByteArray = bytesNow(file) ?: throw FileProblem("$file can't be read: there is no such file")

    override suspend fun write(file: FilePath, bytes: ByteArray) = writeNow(file, bytes).await()

    override suspend fun kind(path: FilePath): FileKind? = kindNow(path)

    override suspend fun entries(directory: FilePath): List<FileEntry> {
        if (kindNow(directory) != FileKind.DIRECTORY) throw FileProblem("$directory can't be read: there is no such directory")
        return entriesNow(directory)
    }

    override suspend fun makeDirectories(directory: FilePath) = makeDirectoriesNow(directory).await()

    override suspend fun delete(path: FilePath) {
        val held = find(path)
        if (held is Directory && held.entries.isNotEmpty()) throw FileProblem("$path can't be deleted: it is not empty")
        deleteNow(path)?.await()
    }

    override suspend fun move(from: FilePath, to: FilePath) = moveNow(from, to).await()

    override suspend fun size(file: FilePath): Long? = (find(file) as? File)?.size

    override suspend fun modified(path: FilePath): Long? = modifiedNow(path)

    override suspend fun realPath(path: FilePath): FilePath {
        if (kindNow(path) == null) throw FileProblem("There is no $path")
        return path
    }

    override suspend fun temporaryDirectory(prefix: String): FilePath {
        while (true) {
            val made = FilePath.of("/tmp").resolve(prefix + kotlin.random.Random.nextLong().toULong().toString(36))
            if (kindNow(made) == null) return made.also { makeDirectories(it) }
        }
    }

    override fun appending(file: FilePath): Appending = behind.appending(file)

    private val ROOT = FilePath.of("/")

    /** What a `.git` holds that says which files git ignores, and of its `info`. */
    private val GIT = setOf("config", "info")
    private val GIT_INFO = setOf("exclude")

    /** The largest file of the person's computer the page holds, and how much of one directory in all, in bytes. */
    private const val LARGEST = 16L shl 20
    private const val MOST = 512L shl 20
}

private fun now(): Double = js("Date.now()")
