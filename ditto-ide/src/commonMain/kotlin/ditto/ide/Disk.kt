package ditto.ide

import toolkit.files.FilePath
import toolkit.text.loc

/**
 * The machine's files, read and written on the calling thread: what the themes and grammars are found and read from (the
 * person's VS Code and JetBrains IDEs, the themes they imported), the documents' files, and the IDE module's file tree.
 * Java's files on the JVM; the host's [toolkit.files.systemFiles] natively.
 */
expect object Disk {
    /** [file]'s text as UTF-8; null where it is no file that reads. */
    fun text(file: FilePath): String?

    fun exists(path: FilePath): Boolean

    fun isDirectory(path: FilePath): Boolean

    /** What [directory] holds, in no order; empty where it is no directory. */
    fun list(directory: FilePath): List<FilePath>

    /** When [path] was last changed, in milliseconds since 1970; 0 where it is not there. */
    fun modified(path: FilePath): Long

    fun makeDirectories(directory: FilePath)

    /** Writes [text] as UTF-8 to [file], over what it held; its directory is there. */
    fun write(file: FilePath, text: String)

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

    /** [file]'s bytes; null where it is no file that reads. */
    fun bytes(file: FilePath): ByteArray?

    /** [file]'s bytes. A [DiskFailure] that says why, as the system does, where they cannot be read. */
    fun read(file: FilePath): ByteArray

    /**
     * Whether the system says nothing is at [path]. Not so where it cannot tell (a directory on the way that may not be
     * searched, a share that does not answer), which [exists] answers false too.
     */
    fun gone(path: FilePath): Boolean

    /**
     * Reads [file] in chunks of up to [chunkSize] bytes, handing the reused buffer and byte count to [onChunk] until
     * end-of-file or [onChunk] returns false. Returns true if the file was opened and read without error, false otherwise.
     */
    fun readChunks(file: FilePath, chunkSize: Int = 1 shl 16, onChunk: (ByteArray, Int) -> Boolean): Boolean

    /** Whether [path] is a file (a link to one included). */
    fun isFile(path: FilePath): Boolean

    /** [file]'s size in bytes; 0 where it is not there. */
    fun size(file: FilePath): Long

    /**
     * Whether [file]'s bytes are [lines] as [encoding] and [separator] write them: compared as they are encoded, a buffer
     * at a time where the platform reads so, with no copy of the whole text made. False where it does not read.
     */
    fun holds(file: FilePath, lines: List<String>, separator: String, encoding: TextEncoding): Boolean

    /**
     * Makes [file] hold what [write] writes, whole or not at all: written to a file beside it first, then moved over it
     * in one step, which succeeds even while another program reads the file. A link is written through to the file it
     * names, and stays a link; the file keeps who may read, write and run it. A [DiskFailure] where it can't be written,
     * and where it is read-only: replacing it needs only its directory, so the system alone would let it go.
     */
    fun writeWhole(file: FilePath, write: (out: (ByteArray) -> Unit) -> Unit)

    /** [path] with every link on its way followed; [path] itself where nothing is there. */
    fun realPath(path: FilePath): FilePath

    /** Makes the empty file [file], whose directory is there. A [DiskFailure] where it can't, or something is there already. */
    fun createFile(file: FilePath)

    /** Makes [directory] and the directories on its way. A [DiskFailure] where it can't. */
    fun createDirectories(directory: FilePath)

    /** Moves [from] to [to], which is not there, in one step where the system can. A [DiskFailure] where it can't. */
    fun move(from: FilePath, to: FilePath)

    /** Copies [from], a file or a directory with all it holds, to [to], which is not there. A [DiskFailure] where it can't. */
    fun copyTree(from: FilePath, to: FilePath)

    /** Deletes [path], a file or a directory with all it holds, for good. A [DiskFailure] where it can't. */
    fun deleteTree(path: FilePath)
}

/** A file that could not be read or written, as the system said. */
class DiskFailure(message: String?, cause: Throwable? = null) : Exception(message, cause)

/** Why a read-only file was left as it is. */
internal fun readOnlyFailure() = DiskFailure("the file is read-only".loc)

/**
 * [path] as shown to the person: full, with [home] (their home directory) redacted to `~` on every platform
 * (`~/OneDrive/Desktop/project`, `~/.dittospace`, `~`).
 */
fun displayPath(path: FilePath, home: FilePath = Disk.home, ignoreCase: Boolean = Disk.windows): String {
    val homeText = home.text
    if (homeText.isEmpty() || homeText == home.root) return path.text
    val prefix = if (homeText.endsWith('/')) homeText else "$homeText/"
    val text = path.text
    return when {
        text.equals(homeText, ignoreCase = ignoreCase) -> "~"
        text.startsWith(prefix, ignoreCase = ignoreCase) -> "~/" + text.substring(prefix.length)
        else -> text
    }
}
