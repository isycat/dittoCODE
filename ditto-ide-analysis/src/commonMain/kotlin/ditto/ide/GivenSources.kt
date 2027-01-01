package ditto.ide

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import toolkit.files.FilePath
import toolkit.files.userHome
import kotlin.concurrent.Volatile

/**
 * Sources a program gives from its memory, which are on no disk: read-only, each with a name and a text. They are found
 * where a file is, by a path of their own: a shader's imports and going to a definition find them, Kotlin is analysed
 * with those a dialect names among its module (its `loneModule`), and a definition in one opens it in a tab,
 * read-only. Nothing is written for them.
 *
 * Given in the process that reads them: a native program whose Kotlin is analysed by a JVM beside it gives them in both.
 * On any thread.
 */
object GivenSources {
    /** One source: its [text], `\n` line ends, and the number of the change that gave it, new with each new text. */
    class Source internal constructor(val text: String, val change: Long)

    private val lock = SynchronizedObject()
    private val listeners = ArrayList<() -> Unit>()

    @Volatile
    private var sources: Map<FilePath, Source> = emptyMap()

    /** The directories sources are given in now, one for each program or library that gives some ([give]). */
    @Volatile
    var directories: List<FilePath> = emptyList()
        private set

    /** How many times what is given changed. */
    @Volatile
    var changes = 0L
        private set

    /** What each source's path starts with: beside the person's directories, a name no program makes a directory of. */
    private val place: FilePath by lazy { FilePath.of(userHome()?.root.orEmpty().ifEmpty { "/" }).resolve("ditto-given-sources") }

    /**
     * Gives [texts], by their names (`render/common.slang`), as [by]'s, a short name for who gives them, shown before
     * each source's own: all it gives from now on, in place of what it gave before; none, to take them back. Returns the
     * directory they are found in, each at its name there, which is the same each time.
     */
    fun give(by: String, texts: Map<String, String>): FilePath {
        require('/' !in by) { "'$by' has a / in it" }
        val directory = directoryOf(by)
        val given = texts.entries.associate { (name, text) -> directory.resolve(checked(name)) to DecodedText.lines(text) }
        val told = synchronized(lock) {
            val before = sources.filterKeys { it.startsWith(directory) }
            if (before.mapValues { it.value.text } == given) return directory
            val change = changes + 1
            sources = (sources - before.keys) + given.mapValues { (file, text) -> before[file]?.takeIf { it.text == text } ?: Source(text, change) }
            directories = (directories - directory) + listOfNotNull(directory.takeIf { given.isNotEmpty() })
            changes = change
            listeners.toList()
        }
        told.forEach { it() }
        return directory
    }

    /** The text of the source given at [file], `\n` line ends; null where none is. */
    fun text(file: FilePath): String? = sources[file]?.text

    /** The source given at [file]; null where none is. */
    fun of(file: FilePath): Source? = sources[file]

    /** Whether any source is given now: where none is, no path has to be looked up. */
    internal val any: Boolean get() = sources.isNotEmpty()

    /** Whether [file] is a source's path, one taken back included: never a file on disk. */
    fun isPlace(file: FilePath): Boolean = file.startsWith(place)

    /** The source at [file] as its tab names it: who gave it, then its name there (`engine/render/common.slang`). */
    fun shownName(file: FilePath): String = file.relativeTo(place)

    /** Has [changed] run after each change of what is given, on the thread that gave it. */
    internal fun listen(changed: () -> Unit) {
        synchronized(lock) { listeners += changed }
    }

    private fun directoryOf(by: String): FilePath = place.resolve(checked(by))

    /** [name], where it can be a path below a directory on every system. */
    private fun checked(name: String): String {
        val fits = name.split('/').all { part ->
            part.isNotBlank() && part != "." && part != ".." && !part.endsWith(' ') && part.none { it in "\\<>:\"|?*" || it < ' ' }
        }
        require(fits) { "'$name' can't name a source: it is no path with / that every system takes" }
        return name
    }
}
