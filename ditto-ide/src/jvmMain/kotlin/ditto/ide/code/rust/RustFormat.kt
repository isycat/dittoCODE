package ditto.ide.code.rust

import ditto.ide.code.FormatterNames
import toolkit.files.path
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.code.CodeFormat
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Rust's formatter: rustfmt, the toolchain's own, run as rust-analyzer runs it for VS Code's Format Document
 * (`run_rustfmt`): found as rust-analyzer finds it (the `RUSTFMT` variable, then `PATH`, then Cargo's own `bin`), started
 * in the file's directory so its `rustfmt.toml` holds, with `--edition` the highest edition of the crates the file is in
 * (as Cargo's metadata gives them) and the text on its standard input; its output is the formatted text. Where the
 * text does not parse, rustfmt leaves it as it is.
 */
object RustFormat : CodeFormat.Formatter {
    override val name = FormatterNames.RUSTFMT

    private val thread = Executors.newSingleThreadExecutor { task -> Thread(task, "ditto-ide-rustfmt").apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()

    /** Why rustfmt left the text as it was. */
    class Failure(message: String) : Exception(message)

    override fun format(text: String, file: toolkit.files.FilePath?, indent: String): Result<String> = runCatching {
        val path = file?.path
        val dir = path?.toAbsolutePath()?.parent?.takeIf { Files.isDirectory(it) }?.toFile() ?: File(System.getProperty("user.dir"))
        val command = ArrayList<String>()
        command += tool("rustfmt")
        path?.let { edition(it.toAbsolutePath()) }?.let { command += listOf("--edition", it) }
        val process = start(command, dir)
        // Written while its output is read, so neither waits on the other's full pipe.
        val writer = Thread({ process.outputStream.use { it.write(text.toByteArray()) } }, "ditto-ide-rustfmt-input").apply { isDaemon = true; start() }
        val errors = StringBuilder()
        val reader = Thread({ errors.append(process.errorStream.readAllBytes().decodeToString()) }, "ditto-ide-rustfmt-errors").apply { isDaemon = true; start() }
        val out = process.inputStream.readAllBytes().decodeToString()
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw Failure("rustfmt took over $TIMEOUT_SECONDS seconds")
        }
        writer.join()
        reader.join()
        val stderr = errors.toString()
        if (process.exitValue() != 0) {
            val missing = "not installed" in stderr || "not available" in stderr
            throw Failure(
                when {
                    missing -> "rustfmt is not installed (rustup component add rustfmt)"
                    process.exitValue() == 1 || stderr.startsWith("error[") || stderr.startsWith("error:") -> "rustfmt could not read it (${stderr.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "it does not parse"})"
                    else -> "rustfmt failed (exit ${process.exitValue()}): ${stderr.trim().lineSequence().firstOrNull().orEmpty()}"
                },
            )
        }
        out.replace("\r\n", "\n").replace('\r', '\n')
    }

    override suspend fun formatOffThread(text: String, file: toolkit.files.FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(dispatcher) {
        format(text, file, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = when (failure) {
        is Failure -> failure.message.orEmpty()
        is java.io.IOException -> "rustfmt could not be started (${failure.message}); it comes with Rust (rustup component add rustfmt)"
        else -> "rustfmt failed (${failure.message ?: failure::class.simpleName})"
    }

    /** [command] started in [dir], as rust-analyzer starts the toolchain's tools: never asking rustup to install one. */
    private fun start(command: List<String>, dir: File): Process =
        ProcessBuilder(command).directory(dir).apply { environment()["RUSTUP_AUTO_INSTALL"] = "0" }.start()

    /**
     * Where the toolchain's [name] is, found as rust-analyzer's `toolchain::Tool::path` finds it: the variable named as
     * it is in capitals, then each directory on `PATH`, then Cargo's own `bin` (`CARGO_HOME`, or `.cargo` in the home
     * directory); its bare name where none has it.
     */
    fun tool(name: String): String {
        System.getenv(name.uppercase())?.let { return it }
        val path = System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).filter { it.isNotEmpty() }
        path.firstNotNullOfOrNull { probe(File(it, name)) }?.let { return it }
        val cargoHome = System.getenv("CARGO_HOME")?.let(::File) ?: File(System.getProperty("user.home"), ".cargo")
        return probe(File(File(cargoHome, "bin"), name)) ?: name
    }

    /** [file], or it with the system's executable extension, where either is a file. */
    private fun probe(file: File): String? {
        val windows = System.getProperty("os.name").startsWith("Windows")
        return sequenceOf(file).plus(if (windows) sequenceOf(File(file.path + ".exe")) else emptySequence()).firstOrNull { it.isFile }?.path
    }

    /** What Cargo's metadata says of one manifest's workspace, kept while its manifests are unchanged. */
    private class Crates(val stamps: Map<Path, Long>, val targets: List<Pair<Path, String>>, val packages: List<Pair<Path, String>>)

    private val crates = ConcurrentHashMap<Path, Crates>()

    /**
     * The edition rust-analyzer gives rustfmt for the file at [file]: the highest of the crates it is in, as Cargo's
     * metadata names them (each target whose root's directory holds it, else its package's); null outside a Cargo
     * package, where rust-analyzer gives none.
     */
    fun edition(file: Path): String? {
        val manifest = generateSequence(file.parent) { it.parent }.map { it.resolve("Cargo.toml") }.firstOrNull { Files.isRegularFile(it) } ?: return null
        val known = crates[manifest]?.takeIf { kept -> kept.stamps.all { (path, stamp) -> stampOf(path) == stamp } }
            ?: metadata(manifest)?.also { crates[manifest] = it } ?: return null
        val inTargets = known.targets.filter { (dir, _) -> file.startsWith(dir) }.map { it.second }
        if (inTargets.isNotEmpty()) return inTargets.maxBy { it.toIntOrNull() ?: 0 }
        return known.packages.filter { (dir, _) -> file.startsWith(dir) }.maxByOrNull { it.first.nameCount }?.second
    }

    private fun stampOf(path: Path): Long = runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrDefault(-1L)

    /** `cargo metadata` for the workspace of [manifest]: each package's and target's edition; null where Cargo cannot say. */
    private fun metadata(manifest: Path): Crates? = runCatching {
        val process = start(listOf(tool("cargo"), "metadata", "--no-deps", "--format-version", "1", "--manifest-path", manifest.toString()), manifest.parent.toFile())
        process.outputStream.close()
        val reader = Thread({ process.errorStream.readAllBytes() }, "ditto-ide-cargo-errors").apply { isDaemon = true; start() }
        val out = process.inputStream.readAllBytes().decodeToString()
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        reader.join()
        if (process.exitValue() != 0) return null
        val root = Json.parseToJsonElement(out).jsonObject
        val targets = ArrayList<Pair<Path, String>>()
        val packages = ArrayList<Pair<Path, String>>()
        val manifests = HashSet<Path>().apply { add(manifest) }
        for (element in root.getValue("packages").jsonArray) {
            val pack = element.jsonObject
            val own = Path.of(pack.string("manifest_path"))
            manifests.add(own)
            packages += own.parent to pack.string("edition")
            for (target in pack.getValue("targets").jsonArray) {
                val t = target.jsonObject
                targets += Path.of(t.string("src_path")).parent to t.string("edition")
            }
        }
        root["workspace_root"]?.jsonPrimitive?.content?.let { manifests.add(Path.of(it).resolve("Cargo.toml")) }
        Crates(manifests.associateWith(::stampOf), targets, packages)
    }.getOrNull()

    private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content

    private const val TIMEOUT_SECONDS = 30L
}
