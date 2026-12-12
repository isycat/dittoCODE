package ditto.ide.code

import ditto.ide.code.kotlin.KotlinOccurrence
import ditto.ide.code.kotlin.KotlinOccurrenceMarks
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.code.kotlin.KotlinAnalysis
import ditto.ide.code.kotlin.KotlinOccurrences
import org.junit.jupiter.api.Assumptions
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * What dittoCODE highlights with the caret in Kotlin (a name's uses, read or written; a function's or loop's exits)
 * against IntelliJ IDEA's own (`IdentifierHighlightingComputer`, dumped by its test framework with the caret at the
 * start of every token but white space of the corpus' Kotlin files: `ditto.ide.jetbrains.carets` names the dump;
 * elsewhere, as in CI, the one kept in `conformance`, which `ditto.ide.record` writes anew).
 *
 * One kind of caret differs on purpose: on an operator, or a literal inside an indexing's brackets, where IntelliJ
 * highlights nothing at the caret itself, as its search misses the uses of some built-in operators (`==`, `<`, `in`,
 * a `String`'s `[]`): there IntelliJ shows nothing, or uses elsewhere but not the one under the caret, and dittoCODE
 * shows the operator's uses, the one under the caret among them. These are counted and listed, not failed.
 */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class IntelliJCaretConformanceTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance")

    @Test
    fun usesUnderTheCaretMatchIntelliJ() {
        val kept = corpus.resolve("intellij-carets.json.gz")
        val given = System.getProperty("ditto.ide.jetbrains.carets")?.let(Path::of)
        Assumptions.assumeTrue(given != null || kept.exists(), "needs IntelliJ's dump, or the one kept")
        val dump = given?.readText() ?: GZIPInputStream(Files.newInputStream(kept)).use { it.readAllBytes().decodeToString() }
        if (given != null && System.getProperty("ditto.ide.record") != null) GZIPOutputStream(Files.newOutputStream(kept)).use { it.write(dump.encodeToByteArray()) }
        val reference = Json.parseToJsonElement(dump).jsonObject
        val report = StringBuilder()
        var carets = 0
        var differ = 0
        val deliberate = StringBuilder()
        val times = ArrayList<Long>()
        var deliberately = 0
        for ((file, entries) in reference) {
            val path = corpus.resolve(file)
            val text = path.readText().replace("\r\n", "\n")
            analysed(path, text) { resolved ->
                for (entry in entries.jsonArray) {
                    val caret = entry.jsonArray[0].jsonPrimitive.int
                    val theirs = entry.jsonArray[1].jsonArray.map { o -> Triple(o.jsonArray[0].jsonPrimitive.int, o.jsonArray[1].jsonPrimitive.int, o.jsonArray[2].jsonPrimitive.content) }.sortedBy { it.first }
                    val started = System.nanoTime()
                    val ours = KotlinOccurrences.at(resolved, caret).orEmpty().map { Triple(it.start, it.end, if (it.write) "W" else "R") }
                    times += (System.nanoTime() - started) / 1000
                    carets++
                    if (ours != theirs && missesOwnOperator(text, caret, theirs)) {
                        deliberately++
                        val line = text.substring(0, caret).count { it == '\n' } + 1
                        deliberate.append("$file:$line @$caret IntelliJ ${theirs.map { describe(text, it) }} dittocode ${ours.size} uses\n")
                    } else if (ours != theirs) {
                        differ++
                        val line = text.substring(0, caret).count { it == '\n' } + 1
                        val word = text.substring(caret).takeWhile { it.isLetterOrDigit() || it == '_' }
                        report.append("$file:$line `$word` @$caret\n  IntelliJ ${theirs.map { describe(text, it) }}\n  dittocode ${ours.map { describe(text, it) }}\n")
                    }
                }
            }
        }
        times.sort()
        println("Uses under the caret took p50 ${times[times.size / 2]} µs, p90 ${times[times.size * 9 / 10]} µs, most ${times.last()} µs")
        println("Uses under the caret: $differ of $carets carets differ from IntelliJ, and $deliberately on operators on purpose\n$report\n$deliberate")
        assertEquals(0, differ, "carets whose uses differ from IntelliJ's:\n$report")
    }

    @Test
    fun anExitOverSeveralLinesIsMarkedOnEach() {
        val text = "fun f(): List<Int> {\n    return listOf(\n        1,\n    )\n}\n"
        val start = text.indexOf("return")
        val end = text.indexOf(")\n}") + 1
        val marks = KotlinOccurrenceMarks.byLine(text, listOf(KotlinOccurrence(start, end, false)))
        assertEquals(listOf(1, 2, 3), marks.keys.sorted())
        assertEquals(4, marks.getValue(1)[0], "from `return` on its line")
        assertEquals(0, marks.getValue(2)[0], "from the start of a following line")
        assertEquals(5, marks.getValue(3)[1], "to the exit's end on its last line")
    }

    /** Whether the caret is on an operator or a literal (no name) and IntelliJ highlights nothing where it stands. */
    private fun missesOwnOperator(text: String, caret: Int, theirs: List<Triple<Int, Int, String>>): Boolean {
        fun isName(at: Int) = at in text.indices && (text[at].isLetter() || text[at] == '_')
        // `in` and `!in` are operators though spelt as words.
        val keyword = Regex("""!?in\b""").matchesAt(text, caret)
        if (!keyword && (isName(caret) || isName(caret - 1)) || caret >= text.length || text[caret].isWhitespace()) return false
        // Inside a string or a comment there is no operator.
        val line = text.substring(text.lastIndexOf('\n', caret - 1) + 1, caret)
        if (line.count { it == '"' } % 2 == 1 || "//" in line) return false
        return theirs.none { it.first <= caret && caret <= it.second }
    }

    private fun describe(text: String, use: Triple<Int, Int, String>): String {
        val line = text.substring(0, use.first).count { it == '\n' } + 1
        return "${use.third}:$line:${text.substring(use.first, use.second)}"
    }

    /** [path]'s text analysed as IntelliJ's dump was made: with the Kotlin standard library and the sources kept beside it. */
    private fun analysed(path: Path, text: String, body: (KotlinAnalysis.Resolved) -> Unit) {
        val libraries = listOf(Regex("""kotlin-stdlib-\d.*\.jar""")) + if (path.name == "Compose.kt") listOf(Regex("""runtime-desktop-.*\.jar""")) else emptyList()
        val stdlib = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
            .filter { jar -> libraries.any { jar.fileName.toString().matches(it) } }.map { it.toFile() }
        val sources = ArrayList<KotlinAnalysis.Source>()
        val context = corpus.resolve(path.name.removeSuffix(".kt") + ".context.zip")
        if (context.exists()) java.util.zip.ZipInputStream(Files.newInputStream(context)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                sources += KotlinAnalysis.Source(entry.name, zip.readAllBytes().decodeToString().replace("\r\n", "\n"))
            }
        }
        // One analysis for each set of libraries, as the editor keeps one: starting the compiler is most of the cost.
        val analysis = analyses.getOrPut(stdlib) { KotlinAnalysis(stdlib) }
        body(analysis.analyse(KotlinAnalysis.Source(path.name, text), sources) ?: error("no tree for ${path.name}"))
    }

    private val analyses = HashMap<List<java.io.File>, KotlinAnalysis>()

    @org.junit.jupiter.api.AfterEach
    fun closeAnalyses() {
        analyses.values.forEach { it.close() }
    }
}
