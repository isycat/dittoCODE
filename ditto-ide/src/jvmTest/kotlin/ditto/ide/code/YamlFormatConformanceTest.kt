package ditto.ide.code

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.yaml.format.YamlFormat
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * YAML formatted as redhat.vscode-yaml 2.0.0 formats it for VS Code (`yaml-format.mjs` running yaml-language-server
 * 2.0.0's own format path over Prettier 3.9.9), each text with indents of 2 and 4 spaces:
 * - `conformance/prettier-yaml/format.json.gz`: Prettier's own YAML format tests, the repository's YAML files and edge
 *   cases. A null output is a text Prettier cannot read, which the formatter must fail on and leave as it is.
 * - `conformance/prettier-yaml/yaml-test-suite.json.gz`: every file of the YAML test suite (data of 2022-01-17), as VS
 *   Code's Format Document leaves it, asked through the extension's own language server: a text it cannot read comes
 *   back as it was, as the editor keeps a text the formatter fails on.
 */
class YamlFormatConformanceTest {
    @Test
    fun yamlFormatsAsRedHatsExtensionFormatsIt() = assertSame("format.json.gz", failureLeavesText = false)

    @Test
    fun theYamlTestSuiteFormatsAsVsCodeFormatsIt() = assertSame("yaml-test-suite.json.gz", failureLeavesText = true)

    private fun assertSame(dumpName: String, failureLeavesText: Boolean) {
        val dump = Json.parseToJsonElement(
            GZIPInputStream(Files.newInputStream(Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/prettier-yaml/$dumpName")))
                .use { it.readAllBytes().decodeToString() },
        ).jsonObject
        val report = StringBuilder()
        var cases = 0
        var differ = 0
        for ((name, case) in dump) {
            val input = (case as JsonObject).getValue("input").jsonPrimitive.content
            for ((size, output) in case.getValue("cases").jsonObject) {
                cases++
                val expected = if (output is JsonNull) null else output.jsonPrimitive.content
                val result = YamlFormat.format(input, null, " ".repeat(size.toInt()))
                val ours = result.getOrNull() ?: if (failureLeavesText) input else null
                if (ours == expected) continue
                differ++
                if (differ > 40) continue
                if (expected == null || ours == null) {
                    val said = result.exceptionOrNull()?.let { YamlFormat.reason(it) } ?: "formatted"
                    report.append("$name (indent $size): expected ${if (expected == null) "a failure" else "output"}, dittocode $said\n")
                    continue
                }
                val at = ours.indices.firstOrNull { it >= expected.length || ours[it] != expected[it] } ?: ours.length
                val line = expected.substring(0, minOf(at, expected.length)).count { it == '\n' }
                report.append("$name (indent $size), line ${line + 1}\n  Prettier ${Json.encodeToString(expected.lines().getOrNull(line))}\n  dittocode ${Json.encodeToString(ours.lines().getOrNull(line))}\n")
            }
        }
        println("YAML formatting ($dumpName): $differ of $cases differ\n$report")
        assertEquals(0, differ, report.toString())
    }
}
