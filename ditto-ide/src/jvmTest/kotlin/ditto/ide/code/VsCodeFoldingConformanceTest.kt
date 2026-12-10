package ditto.ide.code

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.path.exists
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * The fold regions dittoCODE finds for Rust against VS Code's own, as rust-analyzer's language server gives them to VS
 * Code (`ra-folding.py` running its 2026-10-26 release over the corpus) and VS Code takes a provider's ranges
 * (`provider-folding.js`), named by `ditto.ide.vscode.folding`; elsewhere, as in CI, the ones kept in
 * `conformance/vscode`, which `ditto.ide.record` writes anew. First and last line of each region. (Slang folds as
 * clangd does: ClangdFoldingTest.)
 */
class VsCodeFoldingConformanceTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance")

    @Test
    fun indentationFoldsMatchVsCode() {
        val kept = corpus.resolve("vscode/folding.json.gz")
        val given = System.getProperty("ditto.ide.vscode.folding")?.let(Path::of)
        Assumptions.assumeTrue(given != null || kept.exists(), "needs VS Code's regions, or those kept")
        val dump = given?.readText() ?: GZIPInputStream(Files.newInputStream(kept)).use { it.readAllBytes().decodeToString() }
        if (given != null && System.getProperty("ditto.ide.record") != null) GZIPOutputStream(Files.newOutputStream(kept)).use { it.write(dump.encodeToByteArray()) }
        val report = StringBuilder()
        var compared = 0
        var differ = 0
        for ((file, ranges) in Json.parseToJsonElement(dump).jsonObject) {
            val text = corpus.resolve(file).readText().replace("\r\n", "\n")
            val provider = Language.forFile(file).folding ?: error("$file has no folding")
            val starts = IntArray(text.count { it == '\n' } + 2)
            var line = 1
            for (i in text.indices) if (text[i] == '\n') starts[++line] = i + 1
            fun lineOf(offset: Int) = (1..line).last { starts[it] <= offset }
            val ours = provider.regions(text).map { lineOf(it.start) to lineOf(it.end) }
            val theirs = ranges.jsonArray.map { it.jsonArray[0].jsonPrimitive.int to it.jsonArray[1].jsonPrimitive.int }
            compared += theirs.size
            if (ours != theirs) {
                differ++
                report.append("$file\n  VS Code   $theirs\n  dittocode $ours\n")
            }
        }
        println("VS Code folding: $differ files differ, $compared regions\n$report")
        assertEquals(0, differ, report.toString())
    }
}
