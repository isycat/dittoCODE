package ditto.ide.code.kotlin

import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.jetbrains.kotlin.config.LanguageFeature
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
 * Inline against IntelliJ IDEA's own test data (conformance/intellij-inline, its NOTICE): each case's declaration, the
 * one the caret is on or names, inlined as IntelliJ's test inlines it (every use, the declaration then deleted, but kept
 * where the case says `// INLINE_PROPERTY_KEEP: true`), each file's text compared with IntelliJ's; a case IntelliJ
 * refuses must be refused with its message (`// ERROR_K2:`, else `// ERROR:`).
 */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class IntelliJInlineConformanceTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/intellij-inline")

    @Test
    fun inlineMatchesIntelliJ() {
        val cases = Files.walk(corpus).use { paths -> paths.toList() }
            .filter { it.extension == "kt" && it.name.count { c -> c == '.' } == 1 }
            .sorted()
        val known = corpus.resolve("known-differences.txt").takeIf { it.exists() }?.readText()?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() && !it.startsWith("#") }?.toSet() ?: emptySet()
        // The cases to run while working through them (all where unset).
        val only = System.getProperty("ditto.ide.conformance.only")?.let(::Regex)
        val report = StringBuilder()
        val full = StringBuilder()
        var run = 0
        var same = 0
        val differ = ArrayList<String>()
        val sources = cases.associateWith { it.readText().replace("\r\n", "\n") }
        // One analysis for every set of language features the cases are compiled with (`// COMPILER_ARGUMENTS:`), as the
        // IDE keeps one for a project, one held at a time; IntelliJ's test project has the standard library.
        // A case with Java beside it has an analysis of its own, its Java its module's ([ConformanceJava]).
        val groups = cases.groupBy { features(sources.getValue(it)) to ConformanceJava.of(it).takeIf { java -> java.isNotEmpty() } }
        for ((key, group) in groups.entries.sortedBy { it.key.first.size + (if (it.key.second != null) 100 else 0) }) {
            val (features, java) = key
            fun runGroup(analysis: KotlinAnalysis) {
                for (case in group) {
                    val name = corpus.relativize(case).invariantSeparatorsPathString
                    val source = sources.getValue(case)
                    // IntelliJ's test skips a case whose last line says `// IGNORE_K2`.
                    if (source.trimEnd().lines().last().startsWith("// IGNORE_K2")) continue
                    if (only != null && !only.containsMatchIn(name)) continue
                    run++
                    val outcome = runCatching { outcome(analysis, case, source) }.getOrElse { "threw ${it.stackTraceToString().lines().take(14).joinToString("\n    ")}" }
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
        println("Inline: $same of $run IntelliJ cases the same, ${differ.size} differ (${known.size} known)\n$report")
        // Every difference, known or not, for whoever works through them.
        Path.of(System.getProperty("user.dir")).resolve("build/conformance").also(Files::createDirectories).resolve("intellij-inline.txt").let { Files.writeString(it, full.toString()) }
        if (only == null) assertEquals(emptyList(), unexpected, "cases that differ from IntelliJ's and are not known to:\n$report")
        if (only == null) assertEquals(emptyList(), fixed.sorted(), "cases known to differ that no longer do: take them off known-differences.txt")
        // Each result corrected has its reason, and each reason its result.
        val corrected = corpus.resolve("corrected.txt").readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.substringBefore(':').trim() }.toSet()
        val correctedFiles = Files.walk(corpus).use { paths -> paths.toList() }.filter { it.name.endsWith(".dittocode.after") }
            .map { corpus.relativize(it).invariantSeparatorsPathString.removeSuffix(".dittocode.after") }.toSet()
        assertEquals(correctedFiles.sorted(), corrected.sorted(), "each .dittocode.after is listed in corrected.txt with why IntelliJ's result is wrong")
    }

    private fun features(source: String): Set<LanguageFeature> {
        val arguments = source.lines().filter { it.startsWith("// COMPILER_ARGUMENTS:") }.joinToString(" ")
        return buildSet {
            if ("-Xcontext-parameters" in arguments) add(LanguageFeature.ContextParameters)
            if ("-Xnon-local-break-continue" in arguments) add(LanguageFeature.BreakContinueInInlineLambdas)
        }
    }

    /** What differs from IntelliJ in [case], or null where nothing does. */
    private fun outcome(analysis: KotlinAnalysis, case: Path, mainText: String): String? {
        // The case's files: its others (`X.1.kt`) and itself, the caret in one of them.
        val others = Files.list(case.parent).use { it.toList() }
            .filter { it.name.startsWith(case.name.substringBeforeLast('.') + ".") && it.name != case.name && it.extension == "kt" }
            .sorted()
        val files = others + listOf(case)
        val marked = files.map { if (it == case) mainText else it.readText().replace("\r\n", "\n") }
        val withCaret = marked.indices.singleOrNull { "<caret>" in marked[it] } ?: return "no single caret"
        val texts = marked.map { it.replace("<caret>", "") }
        val caret = marked[withCaret].indexOf("<caret>")
        val sources = files.indices.map { KotlinAnalysis.Source(files[it].name, texts[it]) }
        val directives = texts[withCaret]
        val keep = Regex("""// INLINE_PROPERTY_KEEP: (\w+)""").find(directives)?.groupValues?.get(1)?.toBoolean() ?: false
        val expected = directives.lines().filter { it.startsWith("// ERROR_K2: ") }.map { it.removePrefix("// ERROR_K2: ") }
            .ifEmpty { directives.lines().filter { it.startsWith("// ERROR: ") }.map { it.removePrefix("// ERROR: ") } }
            .map { it.replace("\\n", "\n") }
        // Where IntelliJ's result is wrong (corrected.txt says how), the right one, which dittoCODE is held to instead.
        fun after(file: Path): Path? = Path.of("$file.dittocode.after").takeIf { it.exists() }
            ?: Path.of("$file.k2.after").takeIf { it.exists() } ?: Path.of("$file.after").takeIf { it.exists() }
        val module = analysis.analyseModule(sources)
        val found = KotlinInline.find(module, withCaret, caret, analysis::librarySource)
        val result = found.target?.let { KotlinInline.inline(module, it, KotlinInline.Options(keep = keep)) { t -> analysis.analyseModule(files.indices.map { i -> KotlinAnalysis.Source(files[i].name, t[i]) }) } }
        val why = found.why ?: result?.why
        if (found.target == null && found.why == null) {
            // Nothing to inline there: IntelliJ's test then has no result.
            return if (after(case) == null) null else "nothing to inline"
        }
        if (why != null) {
            return if (after(case) == null && expected.size == 1 && expected[0] == why) null
            else "IntelliJ ${if (after(case) != null) "inlines it" else "refuses: ${expected.joinToString(" | ")}"}; dittocode refuses: $why"
        }
        val made = result?.texts ?: return "nothing inlined"
        if (after(case) == null) return "IntelliJ has no result${if (expected.isNotEmpty()) " (refuses: ${expected.joinToString(" | ")})" else ""}"
        val wants = files.map { (after(it)?.readText() ?: return "IntelliJ has no result for ${it.name}").replace("\r\n", "\n").replace("<caret>", "") }
        // Each file made, as the IDE's analysis checks it: no error the code had not, but where IntelliJ's result has it too.
        // Where every file made is IntelliJ's to the character, its errors are IntelliJ's result's: nothing to analyse.
        for (i in files.indices) {
            if (made[i] == texts[i] || made == wants) continue
            val before = errors(analysis, files, texts, i)
            val allowed = errors(analysis, files, wants, i) - before
            val added = errors(analysis, files, made, i) - before
            val unexplained = added.filter { it !in allowed }
            if (unexplained.isNotEmpty()) return "the code made in ${files[i].name} has errors IntelliJ's has not: ${unexplained.joinToString()}\n  IntelliJ:\n${wants[i].prependIndent("    ")}\n  dittocode:\n${made[i].prependIndent("    ")}"
        }
        for (i in files.indices) {
            val want = wants[i]
            // As IntelliJ's test compares them (`assertEqualsToFile`): blanks at the ends of lines left out.
            if (lines(made[i]) != lines(want)) return "text of ${files[i].name}\n  IntelliJ:\n${want.prependIndent("    ")}\n  dittocode:\n${made[i].prependIndent("    ")}"
        }
        return null
    }

    /** The errors the file [index] of [files] holding [texts] has, as the IDE's analysis checks it, each once for every time. */
    private fun errors(analysis: KotlinAnalysis, files: List<Path>, texts: List<String>, index: Int): List<String> {
        val others = files.indices.filter { it != index }.map { KotlinAnalysis.Source(files[it].name, texts[it]) }
        val resolved = analysis.analyse(KotlinAnalysis.Source(files[index].name, texts[index]), others, checkDialects = false) ?: return listOf("unreadable")
        return resolved.diagnostics.filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }.map { it.message }
    }

    private fun lines(s: String) = s.trim().lines().joinToString("\n") { it.trimEnd() }

}
