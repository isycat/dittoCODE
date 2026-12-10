package ditto.ide

import toolkit.files.FilePath

/**
 * The machine's files, read and written on the calling thread, never the interface's: what the themes and grammars are
 * found and read from (the person's VS Code and JetBrains IDEs, the themes they imported). Java's files on the JVM; the
 * host's [toolkit.files.systemFiles] natively.
 */
internal expect object Disk {
    /** [file]'s text as UTF-8; null where it is no file that reads. */
    fun text(file: FilePath): String?

    fun exists(path: FilePath): Boolean

    fun isDirectory(path: FilePath): Boolean

    /** What [directory] holds, in no order; empty where it is no directory. */
    fun list(directory: FilePath): List<FilePath>

    /** When [path] was last changed, in milliseconds since 1970; 0 where it is not there. */
    fun modified(path: FilePath): Long

    fun makeDirectories(directory: FilePath)

    /** Copies [from] to [to], over what [to] held. */
    fun copy(from: FilePath, to: FilePath)

    /** The person's own directory. */
    val home: FilePath

    /** What the program's environment holds under [name] (`PATH`); null for nothing. */
    fun environment(name: String): String?

    /** What separates the directories of `PATH`: `;` on Windows, `:` elsewhere. */
    val pathSeparator: Char

    /** The JVM's system property [name] (the tests' switches); natively none are set. */
    fun property(name: String): String?

    /** Whether the program runs on macOS. */
    val mac: Boolean

    /** Whether the program runs on Windows. */
    val windows: Boolean
}
