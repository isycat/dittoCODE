package ditto.ide.code.rust

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.code.Programs
import toolkit.files.FilePath

/**
 * Why a Cargo workspace's build cannot run, in a line, as a terminal in it says it: its manifest that Cargo cannot read, a
 * toolchain older than a package's `rust-version`, a build script or proc macro that fails. Errors in the code itself are
 * not a cause: they show in their files. rust-analyzer's own status names none of these ("Failed to load workspaces",
 * "refer to the logs"), so Cargo is asked as a terminal would run it.
 */
internal object BuildCause {
    private const val MINUTES = 10L

    /** The cause in [workspace], or null where its build runs (or fails only on errors in its code). Blocks for the run. */
    fun of(workspace: FilePath): String? {
        val metadata = run(workspace, "metadata", "--format-version", "1", "--no-deps") ?: return null
        if (metadata.exit != 0) return cause(metadata.err)
        val check = run(workspace, "check", "--workspace", "--all-targets", "--message-format", "json") ?: return null
        if (check.exit == 0 || codeErrors(check.out)) return null
        return cause(check.err)
    }

    private class Ran(val exit: Int, val out: String, val err: String)

    private fun run(workspace: FilePath, vararg args: String): Ran? =
        Programs.run(listOf(Programs.tool("cargo")) + args, workspace, RustAnalyzer.NO_INSTALL + RustAnalyzer.cargoEnvironment(workspace), timeoutMillis = MINUTES * 60_000)
            ?.let { Ran(it.exit, it.out, it.err) }

    // Whether the compiler reported an error in the code: then the build ran, and its errors show in their files.
    private fun codeErrors(out: String): Boolean = out.lineSequence().any { line ->
        line.contains("\"compiler-message\"") && runCatching {
            val message = Json.parseToJsonElement(line).jsonObject
            message["reason"]?.jsonPrimitive?.content == "compiler-message" &&
                message["message"]?.jsonObject?.get("level")?.jsonPrimitive?.content == "error"
        }.getOrDefault(false)
    }

    /**
     * The first error Cargo printed in [err], on one line: its words up to the first blank line (notes, help and lines
     * said twice left out, at most [LINES] lines), and where a build script or proc macro panicked, its message.
     */
    fun cause(err: String): String? {
        val lines = err.lines()
        val start = lines.indexOfFirst { it.startsWith("error:") }.takeIf { it >= 0 } ?: return null
        val said = ArrayList<String>()
        said += lines[start].removePrefix("error:").trim()
        for (line in lines.drop(start + 1)) {
            if (line.isBlank() || said.size == LINES) break
            if (line.trimStart().let { it.startsWith("note:") || it.startsWith("help:") } || line.trim() in said) continue
            said += line.trim()
        }
        val panicked = lines.indexOfFirst { "panicked at" in it }
        val panic = if (panicked < 0) null else lines.drop(panicked + 1).firstOrNull { it.isNotBlank() }?.trim()
        return (said.joinToString(" ") + (panic?.let { ": $it" } ?: "")).replace(Regex("\\s+"), " ")
    }

    private const val LINES = 3
}
