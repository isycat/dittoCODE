package ditto.ide.code

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.markdown.MarkdownFormat
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Markdown formatted as Markdown All in One 3.6.3 formats it for VS Code (`md-format.js` running the installed
 * extension's own formatter, kept in `conformance/markdown-all-in-one/format.json.gz`, or the dump named by
 * `ditto.ide.markdown.format`): dittoCODE's documents and edge cases (alignment, escaped pipes, CJK, emoji and
 * combining marks, indents, rows longer and shorter than the delimiter row).
 */
class MarkdownFormatConformanceTest {
    @Test
    fun markdownFormatsAsMarkdownAllInOneFormatsIt() {
        val dump = System.getProperty("ditto.ide.markdown.format")?.let { Json.parseToJsonElement(Path.of(it).readText()).jsonObject }
            ?: Json.parseToJsonElement(
                GZIPInputStream(Files.newInputStream(Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/markdown-all-in-one/format.json.gz")))
                    .use { it.readAllBytes().decodeToString() },
            ).jsonObject
        val report = StringBuilder()
        var differ = 0
        for ((name, case) in dump) {
            val input = (case as JsonObject).getValue("input").jsonPrimitive.content
            val expected = case.getValue("output").jsonPrimitive.content
            val ours = MarkdownFormat.format(input, null, "    ").getOrElse { MarkdownFormat.reason(it) }
            if (ours != expected) {
                differ++
                val at = ours.indices.firstOrNull { it >= expected.length || ours[it] != expected[it] } ?: ours.length
                val line = expected.substring(0, minOf(at, expected.length)).count { it == '\n' }
                report.append("$name, line ${line + 1}\n  Markdown All in One ${Json.encodeToString(expected.lines().getOrNull(line))}\n  dittocode           ${Json.encodeToString(ours.lines().getOrNull(line))}\n")
            }
        }
        println("Markdown formatting: $differ of ${dump.size} differ\n$report")
        assertEquals(0, differ, report.toString())
    }
}
