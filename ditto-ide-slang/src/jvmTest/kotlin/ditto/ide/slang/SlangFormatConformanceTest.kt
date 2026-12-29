package ditto.ide.slang

import toolkit.files.filePath
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.slang.SlangFormat
import org.junit.jupiter.api.Assumptions
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Slang formatted as the Slang extension for VS Code (2.0.10) formats it, its language server slangd running
 * clang-format with the extension's defaults (`slang-format.py`, kept in `conformance/slang/format.json.gz`, or the dump
 * named by `ditto.ide.slang.format`): shaders of placeholder words, each also with its indents taken away, and edge cases
 * (`spirv_asm`, `};`, text beyond ASCII), in a directory without a `.clang-format` and one with. Run where the clang-format
 * it was recorded with is the one found.
 */
class SlangFormatConformanceTest {
    @Test
    fun slangFormatsAsTheSlangExtensionFormatsIt() {
        val dump = System.getProperty("ditto.ide.slang.format")?.let { Json.parseToJsonElement(Path.of(it).readText()).jsonObject }
            ?: Json.parseToJsonElement(
                GZIPInputStream(Files.newInputStream(Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/slang/format.json.gz")))
                    .use { it.readAllBytes().decodeToString() },
            ).jsonObject
        val tool = SlangFormat.tool()
        val version = tool?.let { runCatching { ProcessBuilder(it, "--version").start().inputStream.readAllBytes().decodeToString().trim() }.getOrNull() }
        Assumptions.assumeTrue(version == dump.string("clangFormat"), "needs ${dump.string("clangFormat")}, found $version")
        val root = Files.createTempDirectory("slang-format")
        try {
            for ((path, text) in dump.getValue("styles").jsonObject) write(root.resolve(path), text.jsonPrimitive.content)
            val files = dump.getValue("files").jsonObject
            val report = StringBuilder()
            var differ = 0
            for ((path, case) in files) {
                val input = case.jsonObject.string("input")
                val file = root.resolve(path).also { write(it, input) }
                val ours = SlangFormat.format(input, file.filePath, "    ").getOrElse { SlangFormat.reason(it) }
                if (ours != case.jsonObject.string("output")) {
                    differ++
                    if (differ <= 5) report.append("$path\n  slangd    ${Json.encodeToString(case.jsonObject.getValue("output"))}\n  dittocode ${Json.encodeToString(kotlinx.serialization.json.JsonPrimitive(ours))}\n")
                }
            }
            println("Slang formatting: $differ of ${files.size} differ\n$report")
            assertEquals(0, differ, report.toString())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

    private fun write(path: Path, text: String) {
        Files.createDirectories(path.parent)
        Files.writeString(path, text)
    }
}
