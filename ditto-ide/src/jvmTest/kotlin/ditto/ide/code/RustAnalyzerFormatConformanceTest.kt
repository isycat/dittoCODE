package ditto.ide.code

import toolkit.files.filePath
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.code.rust.RustFormat
import org.junit.jupiter.api.Assumptions
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Rust formatted as rust-analyzer's language server formats it for VS Code (`ra-format.py`, its 2026-10-26 release, kept
 * in `conformance/rust-analyzer/format.json.gz`): the same files in the same Cargo workspace (packages of each edition,
 * one taking its edition from the workspace, and files in no package), each formatted whole. Where rust-analyzer gave
 * no edits, rustfmt left the text as it was or could not read it. Run where the rustfmt it was recorded with is found.
 */
class RustAnalyzerFormatConformanceTest {
    @Test
    fun rustFormatsAsRustAnalyzerFormatsIt() {
        val kept = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/rust-analyzer/format.json.gz")
        val dump = Json.parseToJsonElement(GZIPInputStream(Files.newInputStream(kept)).use { it.readAllBytes().decodeToString() }).jsonObject
        val rustfmt = RustFormat.tool("rustfmt")
        val version = runCatching { ProcessBuilder(rustfmt, "--version").start().inputStream.readAllBytes().decodeToString().trim() }.getOrNull()
        Assumptions.assumeTrue(version == dump.getValue("rustfmt").jsonPrimitive.content, "needs ${dump.getValue("rustfmt").jsonPrimitive.content}, found $version")
        val root = Files.createTempDirectory("ra-format")
        try {
            for ((path, text) in dump.getValue("manifests").jsonObject) write(root.resolve(path), text.jsonPrimitive.content)
            val files = dump.getValue("files").jsonObject
            for ((path, case) in files) write(root.resolve(path), case.jsonObject.getValue("input").jsonPrimitive.content)
            val report = StringBuilder()
            var differ = 0
            for ((path, case) in files) {
                val input = case.jsonObject.getValue("input").jsonPrimitive.content
                val expected = case.jsonObject.getValue("output").takeUnless { it is JsonNull }?.jsonPrimitive?.content
                val ours = RustFormat.format(input, root.resolve(path).filePath, "    ")
                val same = if (expected != null) ours.getOrNull() == expected else ours.isFailure || ours.getOrNull() == input
                if (!same) {
                    differ++
                    report.append("$path: rust-analyzer ${if (expected == null) "left it" else "formatted it"}; dittocode ${ours.fold({ if (it == input) "left it" else "formatted it otherwise" }, { RustFormat.reason(it) })}\n")
                }
            }
            println("rust-analyzer formatting: $differ of ${files.size} differ\n$report")
            assertEquals(0, differ, report.toString())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun write(path: Path, text: String) {
        Files.createDirectories(path.parent)
        Files.writeString(path, text)
    }
}
