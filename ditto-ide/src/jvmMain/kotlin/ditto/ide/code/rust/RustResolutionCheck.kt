package ditto.ide.code.rust

import ditto.ide.gradle.BuildFiles
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.PrintStream
import toolkit.files.filePath
import toolkit.files.path
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * Counts the errors the IDE shows on every Rust file of a project, beside the compiler's: each Cargo workspace is opened
 * through [RustAnalyzer] as the editor opens it, every `.rs` file of it opened, and the problems read twice, as the editor
 * shows them as the files are open and typed in (rust-analyzer's own) and again after a save has had `cargo check` read the
 * workspace. `cargo check --workspace --all-targets` is run by the check itself for the same files: its errors are the truth.
 */
object RustResolutionCheck {
    /** One error of the compiler. */
    class CompilerError(val file: Path?, val line: Int, val message: String)

    /** One file's errors: those the editor shows with the file open ([typing]) and after a save and check ([saved]), and the compiler's. */
    class Counted(val file: Path, val typing: List<ditto.ide.lsp.Problem>, val saved: List<ditto.ide.lsp.Problem>, val compiler: List<CompilerError>)

    /**
     * What the check found: [elsewhere] are the compiler's errors in no file it counted (a path dependency's, or a
     * workspace's that rust-analyzer could not read), [unplaced] those in no file at all; [failures] says why a workspace
     * could not be read (rust-analyzer or `cargo check` did not run).
     */
    class Result(val files: List<Counted>, val elsewhere: List<CompilerError>, val unplaced: Int, val failures: Map<Path, String>) {
        val typing: Int get() = files.sumOf { it.typing.count(ditto.ide.lsp.Problem::error) }
        val saved: Int get() = files.sumOf { it.saved.count(ditto.ide.lsp.Problem::error) }
        val compiler: Int get() = files.sumOf { it.compiler.size } + elsewhere.size + unplaced
        val errors: Int get() = typing + saved
    }

    /** The Rust files under [root] (not Cargo's `target` and what tools make), in a set order. */
    fun rustFiles(root: Path): List<Path> {
        val found = ArrayList<Path>()
        fun walk(directory: Path) {
            val children = runCatching { Files.list(directory).use { it.sorted().toList() } }.getOrDefault(emptyList())
            for (child in children) {
                if (child.isDirectory()) {
                    if (!BuildFiles.isMade(child.name) && child.name != "target") walk(child)
                } else if (child.name.endsWith(".rs")) found.add(child.toAbsolutePath().normalize())
            }
        }
        walk(root)
        return found
    }

    /**
     * Checks the Rust files under [root], telling [out] of each step. Waits at most [minutes] for each of a workspace's reads.
     * Writes nothing in the projects it reads but Cargo's `target`: Cargo resolves each workspace into a copy of its
     * Cargo.lock (`CARGO_RESOLVER_LOCKFILE_PATH`, toolchains from 1.97), for its own `cargo check` and rust-analyzer's.
     */
    fun check(root: Path, out: PrintStream, minutes: Long = 10): Result {
        val byWorkspace = rustFiles(root.toAbsolutePath().normalize()).groupBy { RustAnalyzer.workspaceOf(it.filePath)?.path }
        val counted = ArrayList<Counted>()
        val failures = LinkedHashMap<Path, String>()
        val elsewhere = ArrayList<CompilerError>()
        var unplaced = 0
        for ((workspace, files) in byWorkspace) {
            if (workspace == null) continue
            out.println("Rust workspace ${root.relativize(workspace).toString().ifEmpty { "." }}: ${files.size} files")
            val started = System.nanoTime()
            fun since() = "${(System.nanoTime() - started) / 1_000_000} ms"
            val lock = Files.createTempDirectory("rust-check")
            try {
                val variables = mapOf(LOCKFILE_VARIABLE to lock.resolve("Cargo.lock").toString())
                workspace.resolve("Cargo.lock").takeIf(Files::isRegularFile)?.let { Files.copy(it, lock.resolve("Cargo.lock")) }
                RustAnalyzer.cargoEnvironment = { if (it == workspace.filePath) variables else emptyMap() }
                val compiler = compilerErrors(workspace, variables, minutes, out)
                out.println("cargo check: ${compiler.errors.size + compiler.unplaced} errors, ${since()}")
                compiler.failure?.let { failures[workspace] = it }
                unplaced += compiler.unplaced
                val inFiles = files.toSet()
                elsewhere += compiler.errors.filter { it.file !in inFiles }
                val server = runBlocking { RustAnalyzer.start(files.first().filePath) }
                if (server == null || !runBlocking { server.started() }) {
                    failures[workspace] = RustAnalyzer.failure(files.first().filePath) ?: "rust-analyzer did not start"
                    elsewhere += compiler.errors.filter { it.file in inFiles }
                    server?.close()
                    continue
                }
                try {
                    for (file in files) server.opened(file.filePath, Files.readString(file))
                    val loaded = runBlocking { withTimeoutOrNull(minutes * 60_000) { server.loaded.first { it } } }
                    if (loaded == null) failures[workspace] = "rust-analyzer had not loaded the workspace in $minutes minutes"
                    runBlocking { quiet(server) }
                    out.println("as typed: ${files.sumOf { server.problems(it.filePath).value.count(ditto.ide.lsp.Problem::error) }} errors, ${since()}")
                    val typing = files.associateWith { server.problems(it.filePath).value }
                    val checks = server.checks.value
                    server.saved(files.first().filePath)
                    // Where the workspace has nothing for `cargo check` to build, none runs: said, not failed.
                    // Nor where `cargo check` itself cannot run there: no check of rust-analyzer's ends either.
                    if (compiler.failure == null) {
                        val checked = runBlocking { withTimeoutOrNull(CHECK_MILLIS) { server.checks.first { it > checks } } }
                        if (checked == null) out.println("no check of rust-analyzer's ended in ${CHECK_MILLIS / 1000} s after the save")
                    }
                    runBlocking { quiet(server) }
                    out.println("after save: ${files.sumOf { server.problems(it.filePath).value.count(ditto.ide.lsp.Problem::error) }} errors, ${since()}")
                    server.cause.value?.let { out.println("the build cannot run: $it") }
                    for (file in files) counted += Counted(file, typing.getValue(file).filter { it.error }, server.problems(file.filePath).value.filter { it.error }, compiler.errors.filter { it.file == file })
                } finally {
                    server.close()
                }
            } finally {
                lock.toFile().deleteRecursively()
            }
        }
        RustAnalyzer.cargoEnvironment = { emptyMap() }
        return Result(counted, elsewhere, unplaced, failures)
    }

    // Waits until no problems have been published for a few seconds.
    private suspend fun quiet(server: RustAnalyzer.Server) {
        val from = System.currentTimeMillis()
        while (System.currentTimeMillis() - from < 120_000) {
            // Nothing published since the wait began (a file that has no problems is published none): quiet after the same time.
            val last = maxOf(server.lastPublished, from)
            if (System.currentTimeMillis() - last > QUIET_MILLIS) return
            kotlinx.coroutines.delay(500)
        }
    }

    private class Compiler(val errors: List<CompilerError>, val unplaced: Int, val failure: String?)

    /** The errors of `cargo check --workspace --all-targets` in [workspace], as a terminal there runs it. */
    private fun compilerErrors(workspace: Path, variables: Map<String, String>, minutes: Long, out: PrintStream): Compiler {
        val log = Files.createTempFile("cargo-check", ".json")
        val errorLog = Files.createTempFile("cargo-check", ".err")
        try {
            out.println("cargo check --workspace --all-targets")
            val process = ProcessBuilder(ditto.ide.code.Programs.tool("cargo"), "check", "--workspace", "--all-targets", "--message-format", "json")
                .directory(workspace.toFile()).redirectOutput(log.toFile()).redirectError(errorLog.toFile())
                .apply { environment()["RUSTUP_AUTO_INSTALL"] = "0"; environment() += variables }.start()
            if (!process.waitFor(minutes, TimeUnit.MINUTES)) {
                process.destroyForcibly()
                return Compiler(emptyList(), 0, "cargo check did not end in $minutes minutes")
            }
            val errors = ArrayList<CompilerError>()
            var unplaced = 0
            Files.newBufferedReader(log).useLines { lines ->
                for (line in lines) {
                    val message = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                    if (message["reason"]?.jsonPrimitive?.content != "compiler-message") continue
                    val body = message["message"]?.jsonObject ?: continue
                    if (body["level"]?.jsonPrimitive?.content != "error") continue
                    val text = body["message"]?.jsonPrimitive?.content.orEmpty()
                    if (text.startsWith("aborting due to") || text.matches(Regex("\\d+ warnings? emitted"))) continue
                    val primary = (body["spans"] as? JsonArray).orEmpty().map { it.jsonObject }.firstOrNull { it["is_primary"]?.jsonPrimitive?.content == "true" }
                    if (primary == null) { unplaced++; continue }
                    val file = workspace.resolve(primary["file_name"]!!.jsonPrimitive.content).toAbsolutePath().normalize()
                    val error = CompilerError(file, primary["line_start"]!!.jsonPrimitive.int - 1, text)
                    // A file built for several targets (a binary and its test) says each error once for each.
                    if (errors.none { it.file == file && it.line == error.line && it.message == text }) errors += error
                }
            }
            val failure = if (process.exitValue() != 0 && errors.isEmpty() && unplaced == 0) "cargo check failed: " + Files.readString(errorLog).lines().filter { it.isNotBlank() }.take(3).joinToString(" / ") else null
            return Compiler(errors, unplaced, failure)
        } finally {
            Files.deleteIfExists(log)
            Files.deleteIfExists(errorLog)
        }
    }

    /** Writes [result] to [out]: each file with errors (as typed, after save, the compiler's) and the first of each, then the totals. */
    fun report(root: Path, result: Result, out: PrintStream) {
        for ((workspace, failure) in result.failures) out.println("Rust workspace ${root.relativize(workspace)}: $failure")
        for (counted in result.files) {
            val typing = counted.typing.size
            val saved = counted.saved.size
            if (typing == 0 && saved == 0 && counted.compiler.isEmpty()) continue
            out.println("${root.relativize(counted.file)}: as typed $typing (${counted.typing.count { it.source == "rustc" }} from cargo check), after save $saved, compiler ${counted.compiler.size}")
            for (error in counted.saved.take(EXAMPLES)) out.println("    saved ${error.start}: ${error.message.lines().first()} [${error.source}]")
            for (error in counted.typing.filter { t -> counted.saved.none { it.start == t.start && it.message == t.message } }.take(EXAMPLES)) out.println("    typed ${error.start}: ${error.message.lines().first()} [${error.source}]")
            for (error in counted.compiler.take(EXAMPLES)) out.println("    compiler ${error.line + 1}: ${error.message.lines().first()}")
        }
        for (error in result.elsewhere.take(EXAMPLES)) out.println("${error.file?.let { runCatching { root.relativize(it) }.getOrDefault(it) }}: compiler ${error.line + 1}: ${error.message.lines().first()}")
        val withErrors = result.files.count { it.typing.isNotEmpty() || it.saved.isNotEmpty() }
        out.println("${result.files.size} Rust files, $withErrors with editor errors: ${result.typing} as typed, ${result.saved} after save; the compiler's ${result.compiler}")
    }

    private const val EXAMPLES = 3
    private const val LOCKFILE_VARIABLE = "CARGO_RESOLVER_LOCKFILE_PATH"
    private const val QUIET_MILLIS = 5_000L
    private const val CHECK_MILLIS = 120_000L
}
