package ditto.ide.code

import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.code.kotlin.KotlinAnalysis
import ditto.ide.code.kotlin.KotlinIntentions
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
 * The Alt+Enter actions dittoCODE offers in Kotlin against IntelliJ IDEA's own, for the families dittoCODE has: which
 * are offered with the caret at the start of every token of the corpus' Kotlin files, and what each makes of the text
 * and where it leaves the caret, applied by IntelliJ to a copy (dumped by its test framework:
 * `ditto.ide.jetbrains.intentions` names the dump; elsewhere, as in CI, the one kept in `conformance`, which
 * `ditto.ide.record` writes anew).
 */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class IntelliJIntentionConformanceTest {
    // The files the editor's own conformance tests read too.
    private val corpus = Path.of(System.getProperty("user.dir")).resolveSibling("ditto-ide/src/jvmTest/resources/conformance")

    @Test
    fun intentionsMatchIntelliJ() {
        val kept = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/intellij-intentions.json.gz")
        val given = System.getProperty("ditto.ide.jetbrains.intentions")?.let(Path::of)
        Assumptions.assumeTrue(given != null || kept.exists(), "needs IntelliJ's dump, or the one kept")
        val dump = given?.readText() ?: GZIPInputStream(Files.newInputStream(kept)).use { it.readAllBytes().decodeToString() }
        if (given != null && System.getProperty("ditto.ide.record") != null) GZIPOutputStream(Files.newOutputStream(kept)).use { it.write(dump.encodeToByteArray()) }
        val reference = Json.parseToJsonElement(dump).jsonObject
        val report = StringBuilder()
        var carets = 0
        var offered = 0
        var applied = 0
        var differ = 0
        for ((file, entries) in reference) {
            val path = corpus.resolve(file)
            val text = path.readText().replace("\r\n", "\n")
            analysed(path, text) { resolved ->
                for (entry in entries.jsonArray) {
                    val caret = entry.jsonArray[0].jsonPrimitive.int
                    val theirs = entry.jsonArray[1].jsonArray.map { it.jsonArray }.filter { it[2].jsonPrimitive.content in FAMILIES }.map { it[1].jsonPrimitive.content }.sorted()
                    val all = KotlinIntentions.at(resolved, caret)
                    // Every action listed has a name.
                    all.filter { it.text.isBlank() }.forEach { differ++; report.append("$file@$caret an action without a name (${it.family})\n") }
                    val actions = all.filter { it.family in FAMILIES }
                    // What each chooser offers, against the choices IntelliJ applied there.
                    for (chooser in actions.filter { it.choose != null }) {
                        val theirChoices = entry.jsonArray.getOrNull(2)?.jsonArray.orEmpty().map { it.jsonArray[0].jsonPrimitive.content }
                            .filter { it.startsWith(chooser.text + "/") }.map { it.substringAfter('/') }.sorted()
                        val ourChoices = chooser.choose!!.actions.map { it.text }.sorted()
                        if (theirChoices.isNotEmpty() && theirChoices != ourChoices) {
                            differ++
                            report.append("$file@$caret '${chooser.text}' choices\n  IntelliJ $theirChoices\n  dittocode $ourChoices\n")
                        }
                    }
                    val ours = actions.map { it.text }.sorted()
                    carets++
                    offered += theirs.size
                    val where = "$file:${text.substring(0, caret).count { it == '\n' } + 1} ${line(text, caret)}"
                    if (ours != theirs) {
                        differ++
                        report.append("$where\n  IntelliJ $theirs\n  dittocode $ours\n")
                    }
                    // What each makes of the text, where IntelliJ applied it.
                    for (result in entry.jsonArray.getOrNull(2)?.jsonArray.orEmpty()) {
                        val r = result.jsonArray
                        val name = r[0].jsonPrimitive.content
                        // An action that asks which of its own to take is applied through each, named "<action>/<choice>".
                        val (outer, inner) = name.split('/', limit = 2).let { it[0] to it.getOrNull(1) }
                        val listed = actions.firstOrNull { it.text == outer }
                        if (listed != null && (inner != null) != (listed.choose != null)) {
                            differ++
                            report.append("$where '$name': ${if (inner != null) "IntelliJ asks which to take; dittocode does not" else "dittocode asks which to take; IntelliJ does not"}\n")
                            continue
                        }
                        val action = (if (inner != null) listed?.choose?.actions?.firstOrNull { it.text == inner } else listed) ?: run {
                            if (listed != null) {
                                differ++
                                report.append("$where '$name' is not among dittocode's ${listed.choose?.actions?.map { it.text }}\n")
                            }
                            null
                        } ?: continue
                        if (EXCUSED.any { (f, l, n) -> f == file && l == text.substring(0, caret).count { it == '\n' } + 1 && n == name }) continue
                        applied++
                        val change = action.change()
                        val after = ditto.ide.code.kotlin.KotlinChanges.apply(text, change)
                        val wantStart = r[1].jsonPrimitive.int
                        val wantEnd = r[2].jsonPrimitive.int
                        val wantText = r[3].jsonPrimitive.content
                        val want = text.substring(0, wantStart) + wantText + text.substring(wantEnd)
                        val wantCaret = r[4].jsonPrimitive.int
                        val gotCaret = ditto.ide.code.kotlin.KotlinChanges.caretAfter(text, change, caret)
                        if (after != want || gotCaret != wantCaret) {
                            differ++
                            report.append("$where '$name'\n  IntelliJ ${diff(text, want)} caret $wantCaret\n  dittocode ${diff(text, after)} caret $gotCaret\n")
                        }
                    }
                }
            }
        }
        println("Intentions: $differ of $carets carets and $applied applications differ from IntelliJ ($offered offered)\n$report")
        assertEquals(0, differ, "intentions that differ from IntelliJ's:\n$report")
    }

    private fun line(text: String, caret: Int): String {
        val start = text.lastIndexOf('\n', caret - 1) + 1
        val end = text.indexOf('\n', caret).let { if (it < 0) text.length else it }
        return (text.substring(start, caret) + "|" + text.substring(caret, end)).trim().take(100)
    }

    /** What [after] changed of [before]: the text taken and the text put. */
    private fun diff(before: String, after: String): String {
        var prefix = 0
        while (prefix < before.length && prefix < after.length && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (suffix < before.length - prefix && suffix < after.length - prefix && before[before.length - 1 - suffix] == after[after.length - 1 - suffix]) suffix++
        return "@$prefix [${before.substring(prefix, before.length - suffix)}] -> [${after.substring(prefix, after.length - suffix)}]"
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
        ditto.ide.code.kotlin.SharedTestAnalysis.use(stdlib) { analysis -> body(analysis.analyse(KotlinAnalysis.Source(path.name, text), sources) ?: error("no tree for ${path.name}")) }
    }

    private companion object {
        /**
         * Results where IntelliJ's own is broken, as file, line and action: there "Specify type explicitly" finishes
         * through a type template that writes `Pair<Pattern, Charset>` short and imports neither (the code no longer
         * compiles); dittoCODE writes the type as IntelliJ does where it has no template, and imports what it names.
         */
        val EXCUSED = listOf(Triple("IntentionEdges.kt", 122, "Specify type explicitly"))

        /** The families dittoCODE has, as IntelliJ names them. */
        val FAMILIES = setOf(
            "Add name to the argument", "Add names to call arguments", "Remove argument name", "Remove all argument names",
            "Add braces", "Add braces to all branches", "Remove braces", "Specify type explicitly", "Convert to block body",
            "Remove explicit type specification", "Convert to expression body", "Make 'open'", "Expand boolean expression to 'if else'", "Split property declaration",
            "Add names to this argument and all following arguments", "Flip binary expression", "Add labeled return to the last expression in a lambda",
            "Change visibility", "DeMorgan Law", "Convert concatenation to template", "Convert template to concatenated string", "Convert to with", "Convert to run", "Convert to also", "Convert to apply", "Replace 'when' with 'if'", "Replace 'if' with 'when'",
            "Remove redundant cast", "Remove unnecessary non-null assertion (!!)", "Change to 'val'", "Add 'override' modifier", "Remove variable 'unused'",
        )
    }
}
