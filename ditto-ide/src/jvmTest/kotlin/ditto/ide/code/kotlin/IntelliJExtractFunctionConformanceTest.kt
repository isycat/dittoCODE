package ditto.ide.code.kotlin

import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.config.LanguageFeature
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.streams.toList
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Extract function against IntelliJ IDEA's own test data (conformance/intellij-extract-function, its NOTICE): each
 * case's selection extracted as IntelliJ's test extracts it (beside the declaration `// SIBLING:` marks, else in the
 * innermost container; with the case's `// OPTIONS:`; named `__dummyTestFun__` where nothing names it), the text made
 * compared with IntelliJ's and read by the analysis, which must find no error the code had not before and IntelliJ's
 * text does not have; a case
 * IntelliJ refuses must be refused with its messages.
 */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class IntelliJExtractFunctionConformanceTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/intellij-extract-function")

    @Test
    fun extractFunctionMatchesIntelliJ() {
        val cases = Files.walk(corpus).use { paths -> paths.toList() }
            .filter { it.extension == "kt" || it.extension == "kts" }
            .filter { it.name.count { c -> c == '.' } == 1 }
            .sorted()
        val known = corpus.resolve("known-differences.txt").takeIf { it.exists() }?.readText()?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() && !it.startsWith("#") }?.toSet() ?: emptySet()
        // The cases to run while working through them (all where unset).
        val only = System.getProperty("ditto.ide.conformance.only")?.let(::Regex)
        val report = StringBuilder()
        val full = StringBuilder()
        var run = 0
        var same = 0
        val differ = ArrayList<String>()
        // One analysis for every case, as the IDE keeps one for a project, its standard library read once (IntelliJ's test
        // project has the standard library whether or not a case asks for it); the cases compiled with context parameters
        // (`// COMPILER_ARGUMENTS: -Xcontext-parameters`) after, with one of their own, one analysis held at a time.
        val sources = cases.associateWith { it.readText().replace("\r\n", "\n") }
        fun contextual(case: Path) = sources.getValue(case).lines().any { it.startsWith("// COMPILER_ARGUMENTS:") && "-Xcontext-parameters" in it }
        // A case with Java beside it has an analysis of its own, its Java its module's ([ConformanceJava]).
        val groups = cases.groupBy { case ->
            (if (contextual(case)) setOf(LanguageFeature.ContextParameters) else emptySet()) to ConformanceJava.of(case).takeIf { it.isNotEmpty() }
        }
        for ((key, group) in groups.entries.sortedBy { it.key.first.size + (if (it.key.second != null) 100 else 0) }) {
            val (features, java) = key
            fun runGroup(analysis: KotlinAnalysis) {
                for (case in group) {
                    val name = corpus.relativize(case).invariantSeparatorsPathString
                    val source = sources.getValue(case)
                    if (source.lines().any { it.startsWith("// IGNORE_K2") }) continue
                    if (only != null && !only.containsMatchIn(name)) continue
                    run++
                    val outcome = runCatching { outcome(analysis, case, source) }.getOrElse { "threw ${it.stackTraceToString().lines().take(8).joinToString("\n    ")}" }
                    if (outcome == null) same++ else {
                        differ += name
                        full.append("$name: $outcome\n")
                        if (name !in known) report.append("$name: $outcome\n")
                    }
                }
            }
            if (java == null) SharedTestAnalysis.use(ConformanceJava.classpath(false), features, ::runGroup)
            else KotlinAnalysis(ConformanceJava.classpath(true), features, javaSources = ConformanceJava.root(java)).use(::runGroup)
        }
        val unexpected = differ - known
        val fixed = known - differ.toSet()
        println("Extract function: $same of $run IntelliJ cases the same, ${differ.size} differ (${known.size} known)\n$report")
        // Every difference, known or not, for whoever works through them.
        Path.of(System.getProperty("user.dir")).resolve("build/conformance").also(Files::createDirectories).resolve("intellij-extract-function.txt").let { Files.writeString(it, full.toString()) }
        if (only == null) assertEquals(emptyList(), unexpected, "cases that differ from IntelliJ's and are not known to:\n$report")
        if (only == null) assertEquals(emptyList(), fixed.sorted(), "cases known to differ that no longer do: take them off known-differences.txt")
    }

    /** What differs from IntelliJ in [case], or null where nothing does. */
    private fun outcome(analysis: KotlinAnalysis, case: Path, marked: String): String? {
        val selection = marked.indexOf("<selection>")
        val text = marked.replace("<selection>", "").replace("</selection>", "").replace("<caret>", "")
        val caret = marked.indexOf("<caret>")
        if (selection < 0 && caret < 0) return "no selection"
        val close = marked.indexOf("</selection>")
        val start = if (selection < 0) -1 else marked.substring(0, selection).replace("<caret>", "").length
        val end = if (selection < 0) -1 else marked.substring(0, close).replace("<selection>", "").replace("<caret>", "").length
        val firAfter = Path.of("$case.fir.after")
        val afterFile = if (firAfter.exists()) firAfter else Path.of("$case.after")
        val conflictsFile = if (Path.of("$case.fir.conflicts").exists() || firAfter.exists()) Path.of("$case.fir.conflicts") else Path.of("$case.conflicts")
        val others = Files.list(case.parent).use { it.toList() }
            .filter { it.name.startsWith(case.name.substringBeforeLast('.') + ".") && it.name != case.name && it.extension == "kt" && it.name.count { c -> c == '.' } > 1 }
            .map { KotlinAnalysis.Source(it.name, it.readText().replace("\r\n", "\n")) }
        val fileName = case.name
        val options = Regex("""// OPTIONS: (.*)""").find(text)?.groupValues?.get(1)?.split(',')?.map { it.trim().toBoolean() }.let { o ->
            KotlinExtractFunction.Options(
                defaultName = "__dummyTestFun__",
                inferUnitTypeForUnusedValues = o?.getOrNull(0) ?: true,
                enableListBoxing = o?.getOrNull(1) ?: false,
                captureLocalFunctions = o?.getOrNull(3) ?: false,
                // IntelliJ's test replaces every duplicate (`processDuplicatesSilently`).
                processDuplicates = true,
            )
        }
        val sibling = text.indexOf("// SIBLING:").takeIf { it >= 0 }
        return run {
            val before = analysis.analyse(KotlinAnalysis.Source(fileName, text), others, checks = false) ?: return "no tree"
            // A caret with no selection: what it offers, the first as IntelliJ's test chooses it.
            val range = if (start >= 0) start until end else KotlinExtractFunction.atCaret(before, marked.substring(0, caret).length).first()
            val found = KotlinExtractFunction.find(before, range.first, range.last + 1, sibling)
            val result = found.selection?.let { KotlinExtractFunction.extract(before, it, { t -> analysis.analyse(KotlinAnalysis.Source(fileName, t), others) }, options) }
            val why = found.why?.let(::listOf) ?: result?.why.orEmpty()
            val conflicts = result?.extracted?.conflicts.orEmpty()
            if (conflictsFile.exists()) {
                val want = normal(conflictsFile.readText())
                // IntelliJ's test reports a refusal's message, or the conflicts sorted.
                val ours = normal(if (why.isNotEmpty()) why.joinToString("\n") else conflicts.sorted().joinToString(" "))
                return if (ours == want) null else "IntelliJ refuses: $want; dittocode ${if (ours.isEmpty()) "extracts it" else "refuses: $ours"}"
            }
            if (why.isNotEmpty()) return "refused: ${why.joinToString(" | ")}"
            val extracted = result?.extracted ?: return "nothing extracted"
            val made = KotlinChanges.apply(text, extracted.change)
            if (!afterFile.exists()) return "IntelliJ has no result"
            val want = afterFile.readText().replace("\r\n", "\n").replace("<caret>", "").replace("<selection>", "").replace("</selection>", "")
            // As IntelliJ's test compares them (`assertEqualsToFile`): blanks at the ends of lines left out.
            if (lines(made) != lines(want)) return "text\n  IntelliJ:\n${want.prependIndent("    ")}\n  dittocode:\n${made.prependIndent("    ")}"
            if (conflicts.isNotEmpty()) return "conflicts IntelliJ has not: ${conflicts.joinToString(" | ")}"
            // No error the code had not before, unless IntelliJ's result has it too (read only when texts differ: identical texts have identical errors).
            if (made != want) {
                val added = (result.made?.let(::errors) ?: listOf("no tree")) - errors(analysis, fileName, text, others).toSet()
                if (added.isNotEmpty() && (added - errors(analysis, fileName, want, others).toSet()).isNotEmpty()) return "errors IntelliJ's has not: $added"
            }
            null
        }
    }

    private fun lines(s: String) = s.trim().lines().joinToString("\n") { it.trimEnd() }

    /** A message as IntelliJ's test file keeps it: on one line, its HTML read. */
    private fun normal(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").replace(Regex("\\s+"), " ").trim()

    private fun errors(analysis: KotlinAnalysis, name: String, text: String, others: List<KotlinAnalysis.Source>): List<String> =
        analysis.analyse(KotlinAnalysis.Source(name, text), others)?.let(::errors) ?: listOf("no tree")

    private fun errors(resolved: KotlinAnalysis.Resolved): List<String> {
        return resolved.file.collectDescendantsOfType<PsiErrorElement>().map { it.errorDescription } +
            resolved.diagnostics.filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }.map { it.name }
    }

}
