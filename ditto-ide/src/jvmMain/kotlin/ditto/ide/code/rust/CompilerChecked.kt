package ditto.ide.code.rust

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit

/**
 * Which of a Cargo workspace's files the compiler compiled clean as they are on disk now, by Cargo's own rule for a crate
 * being fresh: rustc writes each crate's dep-info (`<crate>-<hash>.d`, every file it read) on every check, and its
 * metadata (`.rmeta`) beside it only when the crate compiled with no error. Cargo keeps them in its build directory:
 * `debug/deps` until 1.99, `debug/build/<crate>/<hash>/out` from 1.100. A crate whose `.rmeta` is newer than
 * every file it read compiled clean with those files as they are; one whose check failed keeps an older `.rmeta`, or none.
 * Read again with [read] after each check.
 */
internal class CompilerChecked(private val root: Path) {
    // Each file the compiler compiled clean, and when the newest metadata of a crate that read it and compiled clean was written.
    @Volatile
    private var clean: Map<Path, FileTime> = emptyMap()

    // Each file the compiler has read for this machine's target, in a check that compiled its crate or failed in it.
    @Volatile
    private var reached: Set<Path> = emptySet()

    // Where Cargo builds the workspace: `cargo metadata`'s build directory (its target directory before Cargo had one), as a
    // terminal's Cargo has it (CARGO_TARGET_DIR, CARGO_BUILD_BUILD_DIR, .cargo/config).
    private val target: Path? by lazy {
        runCatching {
            val process = ProcessBuilder(RustFormat.tool("cargo"), "metadata", "--format-version", "1", "--no-deps", "--offline")
                .directory(root.toFile()).apply { environment()["RUSTUP_AUTO_INSTALL"] = "0" }.redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val out = process.inputStream.readAllBytes().decodeToString()
            if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) null
            else Json.parseToJsonElement(out).jsonObject.let { (it["build_directory"] ?: it["target_directory"])!!.jsonPrimitive.content }.let(Path::of)
        }.getOrNull()
    }

    /** Reads the dep-info of every crate the last checks compiled. Blocks: off the interface's thread. */
    fun read() {
        val target = target ?: return
        // The dev profile's, as `cargo check` builds it: the host's and each target triple's, in either layout.
        fun children(dir: Path): List<Path> = runCatching { Files.newDirectoryStream(dir).use { it.filter(Files::isDirectory) } }.getOrDefault(emptyList())
        val profiles = (listOf(target) + children(target)).map { it.resolve("debug") }.filter { Files.isDirectory(it) }
        val deps = profiles.flatMap { profile ->
            listOf(profile.resolve("deps")) + children(profile.resolve("build")).flatMap { crate -> children(crate).map { it.resolve("out") } }
        }.filter { Files.isDirectory(it) }
        val found = HashMap<Path, FileTime>()
        val read = HashSet<Path>()
        for (dir in deps) {
            val infos = runCatching { Files.newDirectoryStream(dir, "*.d").use { it.toList() } }.getOrDefault(emptyList())
            for (info in infos) {
                val text = runCatching { Files.readString(info) }.getOrNull() ?: continue
                for ((output, inputs) in rules(text)) {
                    if (!output.endsWith(".rmeta")) continue
                    inputs.mapTo(read) { root.resolve(it).toAbsolutePath().normalize() }
                    val metadata = root.resolve(output).normalize()
                    val written = modified(metadata) ?: continue
                    val files = inputs.map { root.resolve(it).toAbsolutePath().normalize() }
                    // Written in the same tick as a file it read is not after it: on a file system with coarse times, never called clean.
                    if (files.any { file -> modified(file)?.let { it >= written } == true }) continue
                    for (file in files) found.merge(file, written) { a, b -> maxOf(a, b) }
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
    fun reached(file: Path): Boolean = file.toAbsolutePath().normalize() in reached

    /** Whether the compiler compiled [file] clean as it is on disk now, by the last [read]. */
    fun clean(file: Path): Boolean {
        val written = clean[file.toAbsolutePath().normalize()] ?: return false
        val changed = modified(file) ?: return false
        return changed < written
    }

    private fun modified(file: Path): FileTime? = runCatching { Files.getLastModifiedTime(file) }.getOrNull()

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
