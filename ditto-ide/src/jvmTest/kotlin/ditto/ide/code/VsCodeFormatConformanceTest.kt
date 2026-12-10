package ditto.ide.code

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.code.languages.JsonFormat
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * dittoCODE's formatters against the ones VS Code formats with, over the cases kept in `conformance/vscode`: JSON as
 * VS Code 1.144's own JSON language server formats it (`json-format.mjs` asking it over LSP as Format Document does, for
 * 4 spaces, 2 spaces and tabs), each case's whole text compared, its line breaks as they were.
 */
class VsCodeFormatConformanceTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/vscode")

    @Test
    fun jsonFormatsAsVsCodeFormatsIt() {
        val dump = GZIPInputStream(Files.newInputStream(corpus.resolve("format-json.json.gz"))).use { it.readAllBytes().decodeToString() }
        val report = StringBuilder()
        var compared = 0
        var differ = 0
        for ((name, case) in Json.parseToJsonElement(dump).jsonObject) {
            val input = case.jsonObject.getValue("input").jsonPrimitive.content
            for ((options, expected) in case.jsonObject.getValue("cases").jsonObject) {
                val (size, kind) = options.split('/')
                val indent = if (kind == "tabs") "\t" else " ".repeat(size.toInt())
                val ours = JsonFormat.format(input, null, indent).getOrThrow()
                compared++
                if (ours != expected.jsonPrimitive.content) {
                    differ++
                    if (differ <= 10) report.append("$name ($options)\n  VS Code   ${Json.encodeToString(expected)}\n  dittocode ${Json.encodeToString(kotlinx.serialization.json.JsonPrimitive(ours))}\n")
                }
            }
        }
        println("VS Code JSON formatting: $differ of $compared differ\n$report")
        assertEquals(0, differ, report.toString())
    }
}
