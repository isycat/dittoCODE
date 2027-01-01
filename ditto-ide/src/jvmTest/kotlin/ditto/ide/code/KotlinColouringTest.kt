package ditto.ide.code

import androidx.compose.runtime.snapshots.Snapshot
import ditto.ide.code.kotlin.KotlinFollow
import toolkit.files.filePath
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import ditto.ide.code.kotlin.KotlinAnalysis
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KotlinColours
import org.junit.jupiter.api.Assumptions
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Kotlin's semantic colours in an open editor: worked out off the interface's thread after typing pauses, put over the
 * text only where it has not changed since, and moved with the text as it is edited until the next analysis.
 */
class KotlinColouringTest {
    private val themes = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/themes")

    private val text = """
        class Bag(val items: List<String>) {
            fun count(): Int = items.size
        }

        fun use(bag: Bag) = bag.count()
    """.trimIndent() + "\n"

    @Test
    fun marksArriveMoveWithEditsAndStaleOnesAreDropped() = runBlocking {
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        val document = KotlinFollow.newDocument()
        val theme = JetBrainsSchemes.load(themes.resolve("isycat.icls"))
        editor.colourFor(theme)
        val file = Path.of("Bag.kt")
        var problems = emptyList<ditto.ide.code.kotlin.KotlinProblem>()
        val following = launch { KotlinFollow.follow(editor, document, file.filePath, null, { emptyList() }, failed = { throw it }, problems = { problems = it }) }
        fun keyAt(line: Int, column: Int): HighlightKey? {
            val tokens = editor.highlighter.tokens(line, Long.MAX_VALUE / 4)
            for (i in tokens.indices step 3) if (column >= tokens[i] && column < tokens[i + 1]) return HighlightKey.byId(tokens[i + 2])
            return null
        }
        suspend fun marksCome(after: Int) = awaitThat("the analysis's marks", step = { Snapshot.sendApplyNotifications() }) { editor.highlighter.marksVersion > after }
        try {
            marksCome(0)
            // `Bag` in `bag: Bag` on line 4 is a class; `items` on line 1 an instance property.
            val bagColumn = text.lines()[4].indexOf(": Bag") + 2
            assertTrue(keyAt(4, bagColumn).toString().contains("KOTLIN_CLASS"), "the class is marked: ${keyAt(4, bagColumn)}")
            val itemsColumn = text.lines()[1].indexOf("items")
            assertTrue(keyAt(1, itemsColumn).toString().contains("KOTLIN_INSTANCE_PROPERTY"), "the property is marked: ${keyAt(1, itemsColumn)}")
            // Typing before the use moves its marks with it, before any new analysis.
            val version = editor.highlighter.marksVersion
            CodeActions.type(editor.apply { select(listOf(Selection(Place(4, 0)))) }, "/* x */ ")
            assertEquals(version, editor.highlighter.marksVersion, "no analysis has run yet")
            assertTrue(keyAt(4, bagColumn + 8).toString().contains("KOTLIN_CLASS"), "the mark moved with the edit: ${keyAt(4, bagColumn + 8)}")
            // Once typing pauses, a new analysis replaces the marks.
            Snapshot.sendApplyNotifications()
            marksCome(version)
            assertTrue(keyAt(4, bagColumn + 8).toString().contains("KOTLIN_CLASS"), "the new analysis marks it: ${keyAt(4, bagColumn + 8)}")
        } finally {
            following.cancel()
        }
    }

    /**
     * A change of theme analyses nothing: under a VS Code theme, whose grammar colours Kotlin, the marks do not show; back
     * under a JetBrains scheme, the last analysis' marks are given again. (A start changes theme as the chosen one's grammar
     * is made ready, which analysed the file a second time.)
     */
    @Test
    fun aChangeOfThemeGivesTheLastAnalysisMarksAgainAndAnalysesNothing() = runBlocking {
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        val document = KotlinFollow.newDocument()
        val scheme = JetBrainsSchemes.load(themes.resolve("isycat.icls"))
        editor.colourFor(scheme)
        var analyses = 0
        val following = launch { KotlinFollow.follow(editor, document, Path.of("Bag.kt").filePath, null, { emptyList() }, failed = { throw it }, problems = { analyses++ }) }
        fun keyAt(line: Int, column: Int): HighlightKey? {
            val tokens = editor.highlighter.tokens(line, Long.MAX_VALUE / 4)
            for (i in tokens.indices step 3) if (column >= tokens[i] && column < tokens[i + 1]) return HighlightKey.byId(tokens[i + 2])
            return null
        }
        val bagColumn = text.lines()[4].indexOf(": Bag") + 2
        try {
            awaitThat("the analysis", step = { Snapshot.sendApplyNotifications() }) { analyses == 1 }
            editor.colourFor(VsCodeThemes.theme(VsCodeThemes.githubDark()))
            assertTrue(!editor.colouredByKeys, "the VS Code theme's grammar colours Kotlin")
            // Each theme long enough for an analysis to have started and ended, were one asked for.
            suspend fun settle() = repeat(40) { Snapshot.sendApplyNotifications(); kotlinx.coroutines.delay(50) }
            settle()
            editor.colourFor(scheme)
            awaitThat("the marks given again", step = { Snapshot.sendApplyNotifications() }) { keyAt(4, bagColumn).toString().contains("KOTLIN_CLASS") }
            settle()
            assertEquals(1, analyses, "a change of theme analyses nothing")
        } finally {
            following.cancel()
        }
    }

    /**
     * A model given for a build the file is not in analyses nothing: the IDE's builds count every model given
     * ([ditto.ide.gradle.GradleBuilds.revision]), and a file is analysed again only for its own build's.
     */
    @Test
    fun anotherBuildsModelAnalysesNothing() = runBlocking {
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        val document = KotlinFollow.newDocument()
        editor.colourFor(JetBrainsSchemes.load(themes.resolve("isycat.icls")))
        var analyses = 0
        val following = launch { KotlinFollow.follow(editor, document, Path.of("Bag.kt").filePath, null, { emptyList() }, failed = { throw it }, problems = { analyses++ }) }
        try {
            awaitThat("the analysis", step = { Snapshot.sendApplyNotifications() }) { analyses == 1 }
            // As a model another build was given counts it (GradleBuilds.publish).
            ditto.ide.gradle.GradleBuilds.changed()
            repeat(40) { Snapshot.sendApplyNotifications(); kotlinx.coroutines.delay(50) }
            assertEquals(1, analyses, "another build's model analyses nothing")
        } finally {
            following.cancel()
        }
    }

    /**
     * A file the host compiles itself is analysed with the host's compiler arguments, in its Kotlin; an open file whose
     * arguments changed is analysed again, and one whose arguments stayed is not. The compiler's environment no file is
     * analysed with any longer is let go of.
     */
    @Test
    fun aFileIsAnalysedWithTheHostsCompilerArguments() = runBlocking {
        val later = "package game\n\nclass Buffer {\n    val items: List<String>\n        field = mutableListOf()\n    fun add(item: String) { items.add(item) }\n}\n"
        val editors = listOf("Hosted.kt", "Other.kt").associateWith { CodeEditor(later, ditto.ide.code.languages.KotlinLanguage) }
        val errors = editors.keys.associateWith { ArrayList<Boolean>() }
        val before = KotlinColouring.hostArguments
        val following = editors.map { (name, editor) ->
            launch { KotlinFollow.follow(editor, KotlinFollow.newDocument(), Path.of(name).filePath, null, { emptyList() }, failed = { throw it }, problems = { found -> errors.getValue(name) += found.any { it.error } }) }
        }
        suspend fun analysed(times: Int) = awaitThat("analysis $times", step = { Snapshot.sendApplyNotifications() }) { errors.getValue("Hosted.kt").size == times && errors.getValue("Other.kt").isNotEmpty() }
        try {
            analysed(1)
            val environments = ArrayList<Int>()
            for ((times, version) in listOf(2 to "2.2", 3 to null)) {
                KotlinColouring.hostArguments = { if (version != null && it.endsWith("Hosted.kt")) listOf("-language-version", version, "-api-version", version) else emptyList() }
                KotlinColouring.hostArgumentsChanged()
                analysed(times)
                environments += KotlinColouring.environments()
            }
            assertEquals(1, environments[0] - environments[1], "the arguments' own environment is let go of with them: $environments")
            repeat(40) { Snapshot.sendApplyNotifications(); kotlinx.coroutines.delay(50) }
            assertEquals(mapOf("Hosted.kt" to listOf(false, true, false), "Other.kt" to listOf(false)), errors.toMap(), "whether each analysis found errors")
        } finally {
            KotlinColouring.hostArguments = before
            following.forEach { it.cancel() }
        }
    }

    /** A file whose last analysis and count are kept beside its project shows them as it opens, before its next analysis. */
    @Test
    fun anOpenedFileShowsWhatIsKeptOfItFirst() = runBlocking {
        val sources = Files.createTempDirectory("ditto-kept-marks")
        try {
            // A build's directory, which what is kept of its files is beside.
            sources.resolve("settings.gradle.kts").toFile().writeText("")
            val text = "package game\n\nclass Bag(val items: List<String>)\n\nfun use(bag: Bag?): Int = bag!!.items.getOrElse(0) { \"\" }.length\n\nval used = use(null)\n"
            val file = sources.resolve("Use.kt")
            file.toFile().writeText(text)
            val document = KotlinFollow.newDocument()
            val analysed = KotlinColouring.colour(document, file, text, sources, emptyMap())
            assertTrue(analysed.hints.isNotEmpty(), "there are hints")
            var counts: List<ditto.ide.code.kotlin.KotlinUsageCount>? = null
            // Another test's editor may stop a count, as any colouring does.
            while (counts == null) counts = KotlinColouring.usageCounts(file, text, sources, emptyMap())
            KotlinColouring.forget(document)
            val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
            val given = ArrayList<String>()
            val again = KotlinFollow.newDocument()
            val following = launch {
                KotlinFollow.follow(
                    editor, again, file.filePath, sources.filePath, { emptyList() }, failed = { throw it },
                    problems = { given += "problems" }, hints = { given += "hints ${it.size}" }, counts = { given += "counts ${it.size}" },
                )
            }
            try {
                awaitThat("the analysis", step = { Snapshot.sendApplyNotifications() }) { "problems" in given }
            } finally {
                following.cancel()
            }
            assertEquals(listOf("hints ${analysed.hints.size}", "counts ${counts.size}", "problems"), given.take(3))
        } finally {
            sources.toFile().deleteRecursively()
        }
    }

    @Test
    fun problemsAreSaidAndNamesGoToWhereTheyWereDeclaredInTheModule() = runBlocking {
        val sources = java.nio.file.Files.createTempDirectory("ditto-kotlin-module")
        try {
            val declared = "package game\n\nclass Bag(val items: List<String>)\n"
            sources.resolve("Bag.kt").toFile().writeText(declared)
            val text = "package game\n\nfun use(bag: Bag): Int = bag.items.size + missing\n"
            val file = sources.resolve("Use.kt")
            file.toFile().writeText(text)
            val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
            val document = KotlinFollow.newDocument()
            editor.colourFor(JetBrainsSchemes.load(themes.resolve("isycat.icls")))
            var problems = emptyList<ditto.ide.code.kotlin.KotlinProblem>()
            val following = launch { KotlinFollow.follow(editor, document, file.filePath, sources.filePath, { emptyList() }, failed = { throw it }, problems = { problems = it }) }
            try {
                awaitThat("the analysis's problems", step = { Snapshot.sendApplyNotifications() }) { problems.isNotEmpty() }
                // `missing` is not declared: one error, on it, with the compiler's message.
                val missing = text.indexOf("missing")
                assertEquals(1, problems.size, problems.joinToString { it.message })
                assertEquals(missing to missing + "missing".length, problems[0].start to problems[0].end)
                assertTrue(problems[0].error && "missing" in problems[0].message, problems[0].message)
                // As the document shows them: under a JetBrains scheme the highlighter paints the error, the view says it.
                CodeScene.captures?.let { directory ->
                    for ((name, theme) in listOf("isycat" to JetBrainsSchemes.load(themes.resolve("isycat.icls")), "github-dark" to VsCodeThemes.theme(VsCodeThemes.githubDark()))) {
                        editor.colourFor(theme)
                        val marks = problems.map { CodeMark(editor.buffer.placeOf(it.start), editor.buffer.placeOf(it.end), it.error, it.message, underlined = !editor.colouredByKeys) }
                        CodeScene(editor, theme, width = 900, height = 120, marks = marks).use { scene -> scene.save(scene.render(), directory.resolve("kotlin-problem-$name.png")) }
                    }
                    editor.colourFor(JetBrainsSchemes.load(themes.resolve("isycat.icls")))
                }
                // `Bag` goes to its class in Bag.kt; `items` to its property there; `bag` to the parameter here.
                val toBag = KotlinColouring.definition(document, file, text, text.indexOf(": Bag") + 3, sources, emptyMap())!!
                assertEquals(sources.resolve("Bag.kt").toAbsolutePath().normalize() to declared.indexOf("Bag("), toBag.file to toBag.offset)
                val toItems = KotlinColouring.definition(document, file, text, text.indexOf("items") + 1, sources, emptyMap())!!
                assertEquals(declared.indexOf("items"), toItems.offset)
                val afterItems = KotlinColouring.definition(document, file, text, text.indexOf("items") + "items".length, sources, emptyMap())!!
                assertEquals(declared.indexOf("items"), afterItems.offset, "the caret just after the name is on it")
                val toParameter = KotlinColouring.definition(document, file, text, text.indexOf("bag.items"), sources, emptyMap())!!
                assertEquals(file.toAbsolutePath().normalize() to text.indexOf("bag:"), toParameter.file to toParameter.offset)
            } finally {
                following.cancel()
            }
        } finally {
            sources.toFile().deleteRecursively()
        }
    }
}
