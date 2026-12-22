package ditto.ide.code.rust

import ditto.ide.Disk
import ditto.ide.code.CodeFormat
import ditto.ide.code.FormatterNames
import ditto.ide.code.Programs
import ditto.ide.code.SharedMap
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import toolkit.files.FilePath

/**
 * Rust's formatter: rustfmt, the toolchain's own, run as rust-analyzer runs it for VS Code's Format Document
 * (`run_rustfmt`): found as rust-analyzer finds it (the `RUSTFMT` variable, then `PATH`, then Cargo's own `bin`), started
 * in the file's directory so its `rustfmt.toml` holds, with `--edition` the highest edition of the crates the file is in
 * (as Cargo's metadata gives them) and the text on its standard input; its output is the formatted text. Where the
 * text does not parse, rustfmt leaves it as it is.
 */
object RustFormat : CodeFormat.Formatter {
    override val name = FormatterNames.RUSTFMT

    /** Why rustfmt left the text as it was. */
    class Failure(message: String) : Exception(message)

    override fun format(text: String, path: FilePath?, indent: String): Result<String> = runCatching {
        val command = ArrayList<String>()
        command += Programs.tool("rustfmt")
        path?.let(::edition)?.let { command += listOf("--edition", it) }
        val ran = try {
            Programs.ran(command, path?.parent?.takeIf { Disk.isDirectory(it) }, ENVIRONMENT, text.encodeToByteArray())
        } catch (failure: Programs.Failed) {
            throw Failure(if (failure.timedOut) "rustfmt took too long and was ended" else "rustfmt could not be started; it comes with Rust (rustup component add rustfmt)")
        }
        if (ran.exit != 0) {
            val missing = "not installed" in ran.err || "not available" in ran.err
            throw Failure(
                when {
                    missing -> "rustfmt is not installed (rustup component add rustfmt)"
                    ran.exit == 1 || ran.err.startsWith("error[") || ran.err.startsWith("error:") -> "rustfmt could not read it (${ran.err.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "it does not parse"})"
                    else -> "rustfmt failed (exit ${ran.exit}): ${ran.err.trim().lineSequence().firstOrNull().orEmpty()}"
                },
            )
        }
        ran.out.replace("\r\n", "\n").replace('\r', '\n')
    }

    override suspend fun formatOffThread(text: String, path: FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(ditto.ide.ioDispatcher) {
        format(text, path, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = when (failure) {
        is Failure -> failure.message.orEmpty()
        else -> "rustfmt failed (${failure.message ?: failure::class.simpleName})"
    }

    /** The toolchain's tools run as rust-analyzer runs them: never asking rustup to install one. */
    private val ENVIRONMENT = mapOf("RUSTUP_AUTO_INSTALL" to "0")

    /** What Cargo's metadata says of one manifest's workspace, kept while its manifests are unchanged. */
    private class Crates(val stamps: Map<FilePath, Long>, val targets: List<Pair<FilePath, String>>, val packages: List<Pair<FilePath, String>>)

    private val crates = SharedMap<FilePath, Crates>()

    /**
     * The edition rust-analyzer gives rustfmt for the file at [file]: the highest of the crates it is in, as Cargo's
     * metadata names them (each target whose root's directory holds it, else its package's); null outside a Cargo
     * package, where rust-analyzer gives none.
     */
    fun edition(file: FilePath): String? {
        val manifest = generateSequence(file.parent) { it.parent }.map { it.resolve("Cargo.toml") }.firstOrNull { Disk.isFile(it) } ?: return null
        val known = crates[manifest]?.takeIf { kept -> kept.stamps.all { (path, stamp) -> Disk.modified(path) == stamp } }
            ?: metadata(manifest)?.also { crates[manifest] = it } ?: return null
        val inTargets = known.targets.filter { (dir, _) -> file.startsWith(dir) }.map { it.second }
        if (inTargets.isNotEmpty()) return inTargets.maxBy { it.toIntOrNull() ?: 0 }
        return known.packages.filter { (dir, _) -> file.startsWith(dir) }.maxByOrNull { it.first.names.size }?.second
    }

    /** `cargo metadata` for the workspace of [manifest]: each package's and target's edition; null where Cargo cannot say. */
    private fun metadata(manifest: FilePath): Crates? = runCatching {
        val command = listOf(Programs.tool("cargo"), "metadata", "--no-deps", "--format-version", "1", "--manifest-path", Programs.systemPath(manifest))
        val ran = Programs.run(command, manifest.parent, ENVIRONMENT) ?: return null
        if (ran.exit != 0) return null
        val root = Json.parseToJsonElement(ran.out).jsonObject
        val targets = ArrayList<Pair<FilePath, String>>()
        val packages = ArrayList<Pair<FilePath, String>>()
        val manifests = hashSetOf(manifest)
        for (element in root.getValue("packages").jsonArray) {
            val pack = element.jsonObject
            val own = FilePath.of(pack.string("manifest_path"))
            manifests.add(own)
            packages += own.parent!! to pack.string("edition")
            for (target in pack.getValue("targets").jsonArray) {
                val t = target.jsonObject
                targets += FilePath.of(t.string("src_path")).parent!! to t.string("edition")
            }
        }
        root["workspace_root"]?.jsonPrimitive?.content?.let { manifests.add(FilePath.of(it).resolve("Cargo.toml")) }
        Crates(manifests.associateWith(Disk::modified), targets, packages)
    }.getOrNull()

    private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content
}
