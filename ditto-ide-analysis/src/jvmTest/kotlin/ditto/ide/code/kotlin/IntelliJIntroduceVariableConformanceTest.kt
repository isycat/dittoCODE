package ditto.ide.code.kotlin

import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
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
 * Introduce variable against IntelliJ IDEA's own test data (conformance/intellij-introduce-variable, its NOTICE): each
 * case's selection (or caret) introduced as IntelliJ's test introduces it (every occurrence but where the case says
 * `REPLACE_SINGLE_OCCURRENCE`, its type written where it says `SPECIFY_TYPE_EXPLICITLY`, declared in the outermost
 * place offered, named in place where it says `INPLACE_VARIABLE_NAME`), the text made compared with IntelliJ's and read
 * by the analysis, which must find no error IntelliJ's text does not have; a case IntelliJ refuses must be refused
 * with its message.
 */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class IntelliJIntroduceVariableConformanceTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/intellij-introduce-variable")

    @Test
    fun introduceVariableMatchesIntelliJ() {
        val cases = Files.walk(corpus).use { paths -> paths.toList() }
            .filter { it.extension == "kt" || it.extension == "kts" }
            .filter { it.name.count { c -> c == '.' } == 1 }
            .sorted()
        val report = StringBuilder()
        var run = 0
        var same = 0
        var differ = 0
        // Two analyses for every case, with the standard library and without it, as the IDE keeps one for a project.
        SharedTestAnalysis.use(emptyList()) { plain ->
            SharedTestAnalysis.use(stdlib()) { withStdlib ->
                for (case in cases) {
                    val name = corpus.relativize(case).invariantSeparatorsPathString
                    val source = case.readText().replace("\r\n", "\n")
                    if (source.lines().any { it.startsWith("// IGNORE_K2") }) continue
                    if (name in JDK_NAMES && !jdkSources) continue
                    run++
                    // A case with Java beside it has an analysis of its own, its Java its module's ([ConformanceJava]).
                    val java = ConformanceJava.of(case)
                    val outcome = runCatching {
                        if (java.isEmpty()) outcome(if ("// WITH_STDLIB" in source) withStdlib else plain, case, source)
                        else KotlinAnalysis(if ("// WITH_STDLIB" in source) ConformanceJava.classpath(withJava = true) else emptyList(), javaSources = ConformanceJava.root(java)).use { outcome(it, case, source) }
                    }.getOrElse { "threw ${it.stackTraceToString().lines().take(6).joinToString("\n    ")}" }
                    if (outcome != null) { differ++; report.append("$name: $outcome\n") } else same++
                }
            }
        }
        println("Introduce variable: $same of $run IntelliJ cases the same, $differ differ${if (jdkSources) "" else " (${JDK_NAMES.size} left out: the JDK has no sources, lib/src.zip; run scripts/cloud-native-setup.sh)"}\n$report")
        assertEquals(0, differ, "cases that differ from IntelliJ's:\n$report")
    }

    /** What differs from IntelliJ in [case], or null where nothing does. */
    private fun outcome(analysis: KotlinAnalysis, case: Path, marked: String): String? {
        val selection = marked.indexOf("<selection>")
        val text = marked.replace("<selection>", "").replace("</selection>", "").replace("<caret>", "")
        val (start, end) = if (selection >= 0) {
            val close = marked.indexOf("</selection>")
            val before = marked.substring(0, close).replace("<selection>", "").replace("<caret>", "")
            marked.substring(0, selection).replace("<caret>", "").length to before.length
        } else marked.substring(0, marked.indexOf("<caret>")).length.let { it to it }
        // IntelliJ's K2 results where they differ from its K1 ones (`.fir.after`, `.fir.conflicts`), as its K2 test reads them.
        val k2 = Path.of("$case.fir.after").exists() || Path.of("$case.fir.conflicts").exists()
        val afterFile = Path.of(if (k2) "$case.fir.after" else "$case.after")
        val conflictsFile = Path.of(if (k2) "$case.fir.conflicts" else "$case.conflicts")
        val others = Files.list(case.parent).use { it.toList() }
            .filter { it.name.startsWith(case.name.substringBeforeLast('.') + ".") && it.name != case.name && it.extension == "kt" && it.name.count { c -> c == '.' } > 1 }
            .map { KotlinAnalysis.Source(it.name, it.readText().replace("\r\n", "\n")) }
        val fileName = case.name
        // The standard library only where the case asks for it, as IntelliJ's test gives it (the built-in types always).
        return run {
            val before = analysis.analyse(KotlinAnalysis.Source(fileName, text), others) ?: return "no tree"
            val range = if (start == end) KotlinIntroduceVariable.around(before, start).firstOrNull() else start until end
            val found = if (range == null) KotlinIntroduceVariable.Found(null, KotlinIntroduceVariable.NO_EXPRESSION) else KotlinIntroduceVariable.find(before, range.first, range.last + 1)
            if (conflictsFile.exists()) {
                val want = conflictsFile.readText().trim()
                return if (found.target == null && found.why == want) null else "IntelliJ refuses: $want; dittocode ${found.why ?: "introduces it"}"
            }
            val target = found.target ?: return "refused: ${found.why}"
            val scope = target.scopes.lastOrNull() ?: return "no scope"
            val options = KotlinIntroduceOptions(all = "// REPLACE_SINGLE_OCCURRENCE" !in text, explicitType = "// SPECIFY_TYPE_EXPLICITLY" in text)
            val introduced = KotlinIntroduceVariable.introduce(before, target, scope, options) ?: return "nothing introduced"
            val made = KotlinChanges.apply(text, introduced.change)
            val after = analysis.analyse(KotlinAnalysis.Source(fileName, made), others) ?: return "no tree after"
            val completed = KotlinIntroduceVariable.completed(before, target, introduced, after, options)
            var result = KotlinChanges.apply(text, completed.change)
            // The name typed in place, over the declaration's and each use's.
            val typed = Regex("""// INPLACE_VARIABLE_NAME: (.*)""").find(text)?.groupValues?.get(1)?.trim()
            if (typed != null) {
                if (completed.names.size > 1) {
                    // A destructuring declaration's names, each typed in its place.
                    val close = result.indexOf(')', completed.declared.first)
                    result = result.replaceRange(completed.declared.first, close, typed.split(',').joinToString(", ") { it.trim() })
                } else for (r in (completed.uses + listOf(completed.declared)).sortedByDescending { it.first }) result = result.replaceRange(r, typed)
            }
            if (!afterFile.exists()) return "IntelliJ has no result"
            val want = afterFile.readText().replace("\r\n", "\n").replace("<caret>", "")
            if (result.trimEnd() != want.trimEnd()) return "text\n  IntelliJ:\n${want.prependIndent("    ")}\n  dittocode:\n${result.prependIndent("    ")}"
            // The same text to the character has IntelliJ's result's errors: nothing to analyse.
            if (result == want) return null
            val ours = errors(analysis, fileName, result, others)
            val theirs = errors(analysis, fileName, want, others)
            val added = ours - theirs.toSet()
            if (added.isNotEmpty()) return "errors IntelliJ's has not: $added"
            null
        }
    }

    private fun errors(analysis: KotlinAnalysis, name: String, text: String, others: List<KotlinAnalysis.Source>): List<String> {
        val resolved = analysis.analyse(KotlinAnalysis.Source(name, text), others) ?: return listOf("no tree")
        return resolved.file.collectDescendantsOfType<PsiErrorElement>().map { it.errorDescription } +
            resolved.diagnostics.filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }.map { it.name }
    }

    private fun stdlib() = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
        .filter { it.fileName.toString().matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }.map { it.toFile() }

    private companion object {
        /** Cases that name a variable by a JDK method's parameter, which the JDK's sources say: left out where it has none. */
        val JDK_NAMES = setOf("explicateTypeArguments/NestedCall.kt", "explicateTypeArguments/DeeperNestedCall.kt")
        val jdkSources = JdkParameterNames.sources(java.io.File(System.getProperty("java.home"))) != null
    }
}
