package ditto.ide.code

import toolkit.ui.spell.LibrarySpell
import toolkit.ui.spell.ProjectWords
import toolkit.ui.spell.SpellChecker
import toolkit.ui.spell.SpellChecking
import toolkit.ui.spell.SpellSession
import toolkit.ui.spell.SpellWords
import org.junit.jupiter.api.Assumptions
import java.io.File
import toolkit.files.filePath
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.test.assertTrue
import toolkit.ui.spell.systemChecker

/**
 * The repository's own documentation as the markdown editor checks it, and its code's comments and strings as the code
 * editor does: the words the system's checker alone marks, and
 * those still marked with [SpellSession]'s layer in front of it (technical words, the project's words, names,
 * abbreviations, compounds), with real typos planted to show they are still caught. On Windows the system's checker is
 * Windows' own; elsewhere Hunspell's British English, where installed (skipped where not). Writes the counts and the
 * words still marked to `build/reports/spell/docs-spelling.txt`.
 */
@Execution(ExecutionMode.CONCURRENT)
class DocsSpellingTest {
    private val typos = listOf(
        "recieve", "teh", "definately", "seperate", "occured", "untill", "wich", "accomodate", "begining", "beleive",
        "goverment", "enviroment", "existance", "foriegn", "neccessary", "noticable", "occassion", "persue", "tommorow",
        "wierd", "rendred", "shaddow", "compiel", "lenght", "widht", "heigth", "verticies", "paramter", "buffr", "texure",
    )

    @Test
    fun theDocsAreMarkedOnlyWhereTheyAreWrong() {
        val checker: SpellChecker? = if (System.getProperty("os.name").startsWith("Linux")) LibrarySpell.find(mapOf("LANG" to "en_GB.UTF-8")) else SpellChecking.systemChecker()
        Assumptions.assumeTrue(checker != null, "a system spell checker")
        checker!!
        val root = File("..").canonicalFile
        val docs = File(root, "docs").listFiles { f -> f.name.endsWith(".md") }.orEmpty().sortedBy { it.name }
        Assumptions.assumeTrue(docs.isNotEmpty(), "the repository's docs")

        val started = System.nanoTime()
        val project = kotlinx.coroutines.runBlocking { ProjectWords.of(root.toPath().filePath) }
        val readMillis = (System.nanoTime() - started) / 1_000_000
        val session = SpellSession(checker).apply { addProjectWords(project) }
        val asked = HashMap<String, Boolean>()

        val before = sortedMapOf<String, Int>()
        val after = sortedMapOf<String, Int>()
        var words = 0
        val checkStarted = System.nanoTime()
        for (doc in docs) {
            val text = doc.readText()
            val regions = SpellRegions.markdown(text)
            val found = SpellWords.find(text, regions)
            words += found.size
            for (w in found) if (asked.getOrPut(w.text) { checker.misspelled(w.text) }) before.merge(w.text, 1, Int::plus)
            for (w in session.check(text, regions)) after.merge(w.text, 1, Int::plus)
        }
        val checkMillis = (System.nanoTime() - checkStarted) / 1_000_000

        // The comments and strings of the engine's own code (not its tests, whose strings plant typos on purpose).
        val codeBefore = sortedMapOf<String, Int>()
        val codeAfter = sortedMapOf<String, Int>()
        var codeWords = 0
        val sources = root.walkTopDown().onEnter { it.name !in setOf("build", ".git", ".gradle", "node_modules") && !it.name.contains("test", ignoreCase = true) }
            .filter { it.isFile && it.extension == "kt" }.toList()
        for (file in sources) {
            val editor = CodeEditor(file.readText(), ditto.ide.code.languages.KotlinLanguage)
            for (line in 0 until editor.buffer.lineCount) editor.highlighter.tokens(line, budgetNanos = Long.MAX_VALUE / 2)
            val regions = SpellRegions.of(editor)
            val found = SpellWords.find(editor.text, regions)
            codeWords += found.size
            for (w in found) if (asked.getOrPut(w.text) { checker.misspelled(w.text) }) codeBefore.merge(w.text, 1, Int::plus)
            for (w in session.check(editor.text, regions)) codeAfter.merge(w.text, 1, Int::plus)
            editor.close()
        }
        val planted = typos.joinToString(" ") { "the $it" }
        val caught = session.check(planted).map { it.text }.toSet()
        val missed = typos.filter { it !in caught }

        val report = buildString {
            appendLine("checker: ${checker.name}; ${docs.size} docs, $words words of prose")
            appendLine("project words: ${project.size}, read in $readMillis ms; technical words: ${session.lexicon.size - project.size}")
            appendLine("marked by the system's checker alone: ${before.values.sum()} times, ${before.size} words")
            appendLine("marked with the layer in front: ${after.values.sum()} times, ${after.size} words (checked in $checkMillis ms)")
            appendLine("code: ${sources.size} Kotlin files, $codeWords words in comments and strings")
            appendLine("code marked by the system's checker alone: ${codeBefore.values.sum()} times, ${codeBefore.size} words")
            appendLine("code marked with the layer in front: ${codeAfter.values.sum()} times, ${codeAfter.size} words")
            appendLine("planted typos caught: ${typos.size - missed.size} of ${typos.size}" + if (missed.isEmpty()) "" else "; missed: $missed")
            appendLine()
            appendLine("still marked, by count:")
            for ((word, count) in after.entries.sortedByDescending { it.value }) appendLine("  $count $word")
            appendLine()
            appendLine("code, still marked, by count:")
            for ((word, count) in codeAfter.entries.sortedByDescending { it.value }) appendLine("  $count $word")
        }
        val out = File("build/reports/spell/docs-spelling.txt")
        out.parentFile.mkdirs()
        out.writeText(report)
        println(report)
        assertTrue(missed.isEmpty(), "every planted typo is caught: $missed")
    }
}
