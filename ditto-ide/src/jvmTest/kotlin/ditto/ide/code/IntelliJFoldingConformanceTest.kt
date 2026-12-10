package ditto.ide.code

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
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
 * The fold regions dittoCODE finds against IntelliJ IDEA's own, region for region: range, placeholder and whether it
 * starts collapsed, for every corpus file of a language dittoCODE folds as IntelliJ does (dumped by its test framework:
 * `ditto.ide.jetbrains.folding` names the dump; elsewhere, as in CI, the one kept in `conformance`, which
 * `ditto.ide.record` writes anew).
 */
class IntelliJFoldingConformanceTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance")

    @Test
    fun foldRegionsMatchIntelliJ() {
        val kept = corpus.resolve("intellij-folding.json.gz")
        val given = System.getProperty("ditto.ide.jetbrains.folding")?.let(Path::of)
        Assumptions.assumeTrue(given != null || kept.exists(), "needs IntelliJ's dump, or the one kept")
        val dump = given?.readText() ?: GZIPInputStream(Files.newInputStream(kept)).use { it.readAllBytes().decodeToString() }
        if (given != null && System.getProperty("ditto.ide.record") != null) GZIPOutputStream(Files.newOutputStream(kept)).use { it.write(dump.encodeToByteArray()) }
        val reference = Json.parseToJsonElement(dump).jsonObject
        val report = StringBuilder()
        var compared = 0
        var differ = 0
        for ((file, regions) in reference) {
            val language = Language.forFile(file)
            val provider = language.folding ?: continue
            val text = corpus.resolve(file).readText().replace("\r\n", "\n")
            fun show(r: FoldRegion) = "${text.substring(0, r.start).count { it == '\n' } + 1}:${r.start}-${r.end} ${r.placeholder}${if (r.collapsedByDefault) " (collapsed)" else ""}"
            val theirs = regions.jsonArray.map { it.jsonArray }.map { FoldRegion(it[0].jsonPrimitive.int, it[1].jsonPrimitive.int, it[2].jsonPrimitive.content, it[3].jsonPrimitive.boolean) }
            val ours = provider.regions(text)
            compared += theirs.size
            for (missing in theirs - ours.toSet()) {
                differ++
                report.append("$file missing ${show(missing)}\n")
            }
            for (extra in ours - theirs.toSet()) {
                differ++
                report.append("$file extra ${show(extra)}\n")
            }
        }
        println("Folding: $differ differences in $compared of IntelliJ's regions\n$report")
        assertEquals(0, differ, "fold regions that differ from IntelliJ's:\n$report")
    }
}
