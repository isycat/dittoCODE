package ditto.ide.code

import ditto.ide.Disk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import toolkit.files.FilePath
import toolkit.shell.ChildProcess

/**
 * The tools a language's analysis runs as a terminal in its directory would run them (Cargo, rust-analyzer, rustfmt),
 * found as rust-analyzer finds them ([tool]), run to their end ([run]).
 */
object Programs {
    /** What a run gave: its exit code and what it wrote to its output and its errors. */
    class Ran(val exit: Int, val out: String, val err: String)

    /** Why a program gave nothing: it could not start, or it was ended for taking too long. */
    class Failed(message: String, val timedOut: Boolean) : Exception(message)

    /** [ran], null where the program gave nothing. */
    fun run(command: List<String>, directory: FilePath?, environment: Map<String, String> = emptyMap(), input: ByteArray? = null, timeoutMillis: Long = 30_000): Ran? =
        try {
            ran(command, directory, environment, input, timeoutMillis)
        } catch (_: Failed) {
            null
        }

    /**
     * Runs [command] in [directory] with [environment] over the program's own, [input] on its standard input, and waits
     * for it to end, at most [timeoutMillis]; [Failed] where it could not start or did not end in time (it is then ended).
     * Blocks: off the interface's thread.
     */
    fun ran(command: List<String>, directory: FilePath?, environment: Map<String, String> = emptyMap(), input: ByteArray? = null, timeoutMillis: Long = 30_000): Ran {
        val process = ChildProcess.start(command, directory, environment) ?: throw Failed("${command.firstOrNull()} could not be started", timedOut = false)
        try {
            return ditto.ide.runBlockingDesktop {
                coroutineScope {
                    // Each pipe read on its own thread, and the input written on another, so none waits on another's full pipe.
                    val written = async(ditto.ide.ioDispatcher) { if (input != null) process.write(input); process.closeInput() }
                    val out = async(ditto.ide.ioDispatcher) { readAll(process::read) }
                    val err = async(ditto.ide.ioDispatcher) { readAll(process::readErrors) }
                    // Waited for outside the timeout, which would otherwise wait for the wait itself.
                    val ended = async(ditto.ide.ioDispatcher) { process.waitFor() }
                    val exit = withTimeoutOrNull(timeoutMillis) { ended.await() }
                    if (exit == null) {
                        // Ending it closes its pipes, which ends the reads.
                        process.end()
                        ended.await()
                    }
                    written.await()
                    val ran = Ran(exit ?: -1, out.await(), err.await())
                    if (exit == null) throw Failed("${command.first()} took over ${timeoutMillis / 1000} seconds", timedOut = true)
                    ran
                }
            }
        } catch (stopped: Throwable) {
            // No longer wanted (its caller interrupted or cancelled): it ends with the wait.
            process.end()
            throw stopped
        } finally {
            process.close()
        }
    }

    private fun readAll(read: (ByteArray) -> Int): String {
        val all = ByteArrayBuilder()
        val buffer = ByteArray(1 shl 14)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            all.add(buffer, n)
        }
        return all.bytes().decodeToString()
    }

    private class ByteArrayBuilder {
        private var bytes = ByteArray(1 shl 14)
        private var size = 0

        fun add(from: ByteArray, count: Int) {
            if (size + count > bytes.size) bytes = bytes.copyOf(maxOf(bytes.size * 2, size + count))
            from.copyInto(bytes, size, 0, count)
            size += count
        }

        fun bytes(): ByteArray = bytes.copyOf(size)
    }

    /**
     * Where the toolchain's [name] is, found as rust-analyzer's `toolchain::Tool::path` finds it: the variable named as
     * it is in capitals, then each directory on `PATH`, then Cargo's own `bin` (`CARGO_HOME`, or `.cargo` in the home
     * directory); its bare name where none has it.
     */
    fun tool(name: String): String {
        if ('/' in name || '\\' in name) return probe(FilePath.of(name)) ?: name
        Disk.environment(name.uppercase())?.let { return it }
        val path = Disk.environment("PATH").orEmpty().split(Disk.pathSeparator).filter { it.isNotEmpty() }
        path.firstNotNullOfOrNull { probe(FilePath.of(it).resolve(name)) }?.let { return it }
        val cargoHome = Disk.environment("CARGO_HOME")?.let(FilePath::of) ?: Disk.home.resolve(".cargo")
        return probe(cargoHome.resolve("bin").resolve(name)) ?: name
    }

    /** [file], or it with the system's executable extension, where either is a file; as the system writes paths. */
    private fun probe(file: FilePath): String? {
        val found = sequenceOf(file).plus(if (Disk.windows) sequenceOf(FilePath.of(file.text + ".exe"), FilePath.of(file.text + ".cmd")) else emptySequence()).firstOrNull { Disk.isFile(it) }
        return found?.let(::systemPath)
    }

    /** [file] as the system writes paths, for a program's arguments: with `\\` on Windows. */
    fun systemPath(file: FilePath): String = if (Disk.windows) file.text.replace('/', '\\') else file.text
}

/** Whether this system's build starts programs ([Programs]): every one but the browser's. */
expect val startsPrograms: Boolean

/**
 * [file] as a `file:` URI in ASCII, as Java's URI.toASCIIString writes it (`file:///D:/a%20b/%C3%BCn.rs`): every byte of
 * its UTF-8 outside a path's own characters escaped, on every system. What a language server is told.
 */
fun fileUri(file: FilePath): String = buildString {
    append("file://")
    if (!file.text.startsWith("/")) append('/')
    for (byte in file.text.encodeToByteArray()) {
        val b = byte.toInt() and 0xFF
        val c = b.toChar()
        when {
            b < 0x80 && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "/-._~:!$&'()*+,;=@") -> append(c)
            else -> append('%').append(HEX[b shr 4]).append(HEX[b and 15])
        }
    }
}

/** The file a `file:` URI names, its escapes read (`file:///d%3A/a%20b` is `d:/a b`, its drive in capitals); null for another URI. */
fun fileOfUri(uri: String): FilePath? {
    if (!uri.startsWith("file:", ignoreCase = true)) return null
    var rest = uri.substring(5)
    if (rest.startsWith("//")) rest = rest.substring(2).let { it.substring(it.indexOf('/').takeIf { at -> at >= 0 } ?: return null) }
    val bytes = ArrayList<Byte>()
    var i = 0
    while (i < rest.length) {
        val c = rest[i]
        if (c == '%' && i + 2 <= rest.lastIndex) {
            val value = rest.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
            bytes += value.toByte()
            i += 3
        } else {
            for (b in c.toString().encodeToByteArray()) bytes += b
            i++
        }
    }
    var path = bytes.toByteArray().decodeToString()
    // A Windows path: `/D:/x` is `D:/x`.
    if (path.length >= 3 && path[0] == '/' && path[2] == ':' && path[1].isLetter()) path = path[1].uppercaseChar() + path.substring(2)
    return FilePath.of(path)
}

private const val HEX = "0123456789ABCDEF"
