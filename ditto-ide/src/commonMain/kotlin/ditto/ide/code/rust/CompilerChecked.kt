package ditto.ide.code.rust

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.Disk
import ditto.ide.code.Programs
import kotlin.concurrent.Volatile
import toolkit.files.FilePath

/**
 * Which of a Cargo workspace's files the compiler compiled clean as they are on disk now, by Cargo's own rule for a crate
 * being fresh: rustc writes each crate's dep-info (`<crate>-<hash>.d`, every file it read) on every check, and its
 * metadata (`.rmeta`) beside it only when the crate compiled with no error. Cargo keeps them in its build directory:
 * `debug/deps` until 1.99, `debug/build/<crate>/<hash>/out` from 1.100. A crate whose `.rmeta` is newer than
 * every file it read compiled clean with those files as they are; one whose check failed keeps an older `.rmeta`, or none.
 * Read again with [read] after each check.
 */
internal class CompilerChecked(private val root: FilePath) {
    // Each file the compiler compiled clean, and when the newest metadata of a crate that read it and compiled clean was written.
    @Volatile
    private var clean: Map<FilePath, Long> = emptyMap()

    // Each file the compiler has read for this machine's target, in a check that compiled its crate or failed in it.
    @Volatile
    private var reached: Set<FilePath> = emptySet()

    // Where Cargo builds the workspace: `cargo metadata`'s build directory (its target directory before Cargo had one), as a
    // terminal's Cargo has it (CARGO_TARGET_DIR, CARGO_BUILD_BUILD_DIR, .cargo/config).
    private val target: FilePath? by lazy {
        runCatching {
            val ran = Programs.run(listOf(Programs.tool("cargo"), "metadata", "--format-version", "1", "--no-deps", "--offline"), root, RustAnalyzer.NO_INSTALL)
            if (ran == null || ran.exit != 0) null
            else Json.parseToJsonElement(ran.out).jsonObject.let { (it["build_directory"] ?: it["target_directory"])!!.jsonPrimitive.content }.let(FilePath::of)
        }.getOrNull()
    }

    /** Reads the dep-info of every crate the last checks compiled. Blocks: off the interface's thread. */
    fun read() {
        val target = target ?: return
        // The dev profile's, as `cargo check` builds it: the host's and each target triple's, in either layout.
        fun children(dir: FilePath): List<FilePath> = Disk.list(dir).filter { Disk.isDirectory(it) }
        val profiles = (listOf(target) + children(target)).map { it.resolve("debug") }.filter { Disk.isDirectory(it) }
        val deps = profiles.flatMap { profile ->
            listOf(profile.resolve("deps")) + children(profile.resolve("build")).flatMap { crate -> children(crate).map { it.resolve("out") } }
        }.filter { Disk.isDirectory(it) }
        val found = HashMap<FilePath, Long>()
        val read = HashSet<FilePath>()
        for (dir in deps) {
            val infos = Disk.list(dir).filter { it.name.endsWith(".d") && Disk.isFile(it) }
            for (info in infos) {
                val text = Disk.text(info) ?: continue
                for ((output, inputs) in rules(text)) {
                    if (!output.endsWith(".rmeta")) continue
                    inputs.mapTo(read) { root.resolve(it) }
                    val metadata = root.resolve(output)
                    val written = modified(metadata) ?: continue
                    val files = inputs.map { root.resolve(it) }
                    // Written in the same tick as a file it read is not after it: on a file system with coarse times, never called clean.
                    if (files.any { file -> modified(file)?.let { it >= written } == true }) continue
                    for (file in files) found[file] = maxOf(found[file] ?: written, written)
                }
            }
        }
        clean = found
        reached = read
    }

    /**
     * Whether the compiler has read [file] for this machine's target, by the last [read]: its crate compiled, or failed
     * in its own code. A file it never read (a crate for another system whose dependencies refuse this one, a check
     * that stopped at a build script before it) it can neither confirm nor refute.
     */
    fun reached(file: FilePath): Boolean = file in reached

    /** Whether the compiler compiled [file] clean as it is on disk now, by the last [read]. */
    fun clean(file: FilePath): Boolean {
        val written = clean[file] ?: return false
        val changed = modified(file) ?: return false
        return changed < written
    }

    // When [file] last changed, in milliseconds; null where there is none.
    private fun modified(file: FilePath): Long? = Disk.modified(file).takeIf { it > 0L }

    companion object {
        /**
         * A dep-info file's rules: each output and the files it was made from. Make's syntax as rustc writes it: `out: in in`,
         * a space in a path escaped as `\ `; on Windows a drive's colon is followed by a backslash, never by a space.
         */
        fun rules(text: String): List<Pair<String, List<String>>> = text.lineSequence().mapNotNull { line ->
            val colon = line.indexOf(": ").takeIf { it > 0 } ?: line.takeIf { it.endsWith(":") }?.let { it.length - 1 } ?: return@mapNotNull null
            val output = line.substring(0, colon).replace("\\ ", " ")
            val inputs = ArrayList<String>()
            val word = StringBuilder()
            var i = colon + 1
            while (i < line.length) {
                val c = line[i]
                when {
                    c == '\\' && i + 1 < line.length && line[i + 1] == ' ' -> { word.append(' '); i++ }
                    c == ' ' -> if (word.isNotEmpty()) { inputs += word.toString(); word.clear() }
                    else -> word.append(c)
                }
                i++
            }
            if (word.isNotEmpty()) inputs += word.toString()
            output to inputs
        }.toList()
    }
}
