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

    /** An analysis first asked for by a thread with no class loader, as the native program's are, has one to load by. */
    @Test
    fun theAnalysisThreadHasAClassLoaderWhoeverStartsIt() {
        var made: Thread? = null
        Thread { made = ditto.ide.code.kotlin.analysisThreads.newThread {} }.apply { contextClassLoader = null; start(); join() }
        assertEquals(KotlinColouring::class.java.classLoader, made!!.contextClassLoader)
    }

    /** A call an anonymous object makes on itself is coloured, as any other: its class has no name to look it up by. */
    @Test
    fun aCallAnAnonymousObjectMakesOnItselfIsColoured() {
        val source = "package game\n\ninterface Walker { fun step() = Unit; fun walk() }\n\nval walker = object : Walker {\n    override fun walk() { step(); rest { step() } }\n    fun rest(then: () -> Unit) = then()\n}\n"
        ditto.ide.code.kotlin.SharedTestAnalysis.use(KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() }) { analysis ->
            val marks = KotlinColours.marks(analysis.analyse(KotlinAnalysis.Source("Walker.kt", source), emptyList())!!)
            assertTrue(marks.any { source.startsWith("rest {", it.start) }, "the call is coloured")
        }
    }

    /**
     * An analysis whose text or build changed is stopped wherever it is (IDE-31): at each file of each phase, its trees
     * included, so the next one waits for none; and stopping leaves nothing behind that changes the next one's marks.
     */
    @Test
    fun aStoppedAnalysisEndsWhereItIsAndTheNextGivesWhatAnUnstoppedOneGives() {
        val declared = "package game\n\nclass Bag(val items: List<String>) {\n    val first get() = items.firstOrNull()?.length\n}\n"
        val used = "package game\n\nfun use(bag: Bag?): Int = bag?.first ?: bag!!.items.size\n"
        val others = listOf(KotlinAnalysis.Source("Bag.kt", declared), KotlinAnalysis.Source("Other.kt", "package game\n\nval other = listOf(1).size\n"))
        val target = KotlinAnalysis.Source("Use.kt", used)
        KotlinAnalysis(KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() }).use { analysis ->
            val unstopped = KotlinColours.marks(analysis.analyse(target, others)!!).map { Triple(it.start, it.end, it.key) }
            assertTrue(unstopped.isNotEmpty(), "there are marks to compare")
            // How often a whole analysis asks: each ask is a place it can stop. One of files analysed already asks less.
            var asks = 0
            analysis.releaseModules()
            analysis.analyse(target, others, stop = { asks++; false })
            assertTrue(asks > others.size + 1, "it asks before each file's tree and each phase, $asks times")
            for (at in 0 until asks) {
                var asked = 0
                analysis.releaseModules()
                val stopped = runCatching { analysis.analyse(target, others, stop = { asked++ == at }) }.exceptionOrNull()
                assertTrue(stopped is java.util.concurrent.CancellationException, "stopped at ask $at: $stopped")
                assertEquals(at + 1, asked, "it stops at the ask that said so")
                assertEquals(unstopped, KotlinColours.marks(analysis.analyse(target, others)!!).map { Triple(it.start, it.end, it.key) }, "the analysis after one stopped at ask $at")
            }
        }
    }

    /**
     * The trees of files unchanged since the last analysis are that analysis' trees (they are not parsed again), and an
     * analysis over them gives what one over fresh trees gives, in turn with a module's analysis over the same files.
     */
    @Test
    fun unchangedFilesKeepTheirTreesAndTheAnalysisIsAFreshOnes() {
        val declared = "package game\n\nclass Bag(val items: List<String>) {\n    val first get() = items.firstOrNull()?.length\n}\n"
        val others = listOf(KotlinAnalysis.Source("Bag.kt", declared), KotlinAnalysis.Source("Other.kt", "package game\n\nval other = listOf(1).size\n"))
        fun target(n: Int) = KotlinAnalysis.Source("Use.kt", "package game\n\nfun use(bag: Bag?): Int = bag?.first ?: bag!!.items.size + $n\n")
        val classpath = KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() }
        val fresh = ditto.ide.code.kotlin.SharedTestAnalysis.use(classpath) { analysis -> KotlinColours.marks(analysis.analyse(target(2), others)!!).map { Triple(it.start, it.end, it.key) } }
        KotlinAnalysis(classpath).use { analysis ->
            val first = analysis.analyse(target(1), others)!!
            analysis.analyseModule(listOf(target(1)) + others)
            val second = analysis.analyse(target(2), others)!!
            assertEquals(first.others.map { it.name }, second.others.map { it.name })
            assertTrue(first.others.zip(second.others).all { (a, b) -> a === b }, "the unchanged files' trees are kept")
            assertTrue(first.file !== second.file, "the changed file is parsed again")
            assertEquals(fresh, KotlinColours.marks(second).map { Triple(it.start, it.end, it.key) }, "the marks are a fresh analysis' marks")
        }
    }

    /** A window that closes cancels its questions and runs nothing more: they wait no longer, and usages are counted after. */
    @Test
    fun aQuestionWhoseWindowClosedHoldsNoCount() = runBlocking {
        val sources = Files.createTempDirectory("ditto-closed")
        try {
            val text = "package game\n\nfun made() = 1\nval used = made()\n"
            val file = sources.resolve("Made.kt")
            file.toFile().writeText(text)
            // The window's thread: what is given it once closed is never run.
            var closed = false
            val window = object : kotlinx.coroutines.CoroutineDispatcher() {
                override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { if (!closed) block.run() }
            }
            val document = KotlinFollow.newDocument()
            val asking = kotlinx.coroutines.CoroutineScope(window + kotlinx.coroutines.Job())
            val colouring = launch(kotlinx.coroutines.Dispatchers.IO) { KotlinColouring.colour(document, file, text, sources, emptyMap()) }
            val other = KotlinFollow.newDocument()
            repeat(20) {
                asking.launch { KotlinColouring.uses(file, text, text.indexOf("made"), sources, emptyMap()) }
                asking.launch { KotlinColouring.colour(other, file, text, sources, emptyMap()) }
            }
            closed = true
            asking.cancel()
            colouring.join()
            val counts = kotlinx.coroutines.withTimeout(60_000) {
                var counts: List<ditto.ide.code.kotlin.KotlinUsageCount>? = null
                while (counts == null) counts = KotlinColouring.usageCounts(file, text, sources, emptyMap())
                counts
            }
            assertEquals(listOf(1, 0), counts.map { it.count })
            KotlinColouring.forget(document)
            KotlinColouring.forget(other)
        } finally {
            sources.toFile().deleteRecursively()
        }
    }

    /**
     * What a file's analysis and count gave is kept beside its project (ditto.ide.code.kotlin.StoredMarks), and given for
     * the same text: its colours without its errors, its hints and its usage counts, before its next analysis.
     */
    @Test
    fun whatAnAnalysisGaveIsKeptForTheSameText() = runBlocking {
        val sources = Files.createTempDirectory("ditto-kept-marks")
        val keptIn = KotlinColouring.keptIn
        KotlinColouring.keptIn = { if (it.startsWith(sources)) sources else null }
        try {
            val declared = "package game\n\nclass Bag(val items: List<String>) {\n    val first get() = items.firstOrNull()?.length\n}\n"
            sources.resolve("Bag.kt").toFile().writeText(declared)
            val text = "package game\n\nfun use(bag: Bag?): Int = bag?.first ?: bag!!.items.size\n\nval used = use(null)\nval wrong = missing\n"
            val file = sources.resolve("Use.kt")
            file.toFile().writeText(text)
            val document = KotlinFollow.newDocument()
            val analysed = KotlinColouring.colour(document, file, text, sources, emptyMap())
            assertTrue(analysed.hints.isNotEmpty() && analysed.problems.any { it.error }, "there are hints and an error")
            var counts: List<ditto.ide.code.kotlin.KotlinUsageCount>? = null
            // Another test's editor may stop a count, as any colouring does.
            while (counts == null) counts = KotlinColouring.usageCounts(file, text, sources, emptyMap())
            val kept = KotlinColouring.stored(file, text)!!
            assertTrue(Files.list(sources.resolve(".${toolkit.files.Product.id}/cache/kotlin-marks")).use { files -> files.map { it.fileName.toString() }.sorted().toList() }.let { it.size == 2 && it.last() == "last" }, "beside the project, one file, and which was last")
            val fresh = ditto.ide.code.kotlin.SharedTestAnalysis.use(KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() }) { analysis ->
                val resolved = analysis.analyse(KotlinAnalysis.Source("Use.kt", text), listOf(KotlinAnalysis.Source("Bag.kt", declared)))!!
                KotlinColours.byLine(text, KotlinColours.marks(resolved, problems = { it.severity != org.jetbrains.kotlin.diagnostics.Severity.ERROR }))
            }
            assertEquals(fresh.map { it?.toList() }, kept.lines.lines.map { it?.toList() }, "the kept colours are a fresh analysis', its errors left out")
            assertEquals(analysed.hints.map { it.offset to it.text }, kept.hints.map { it.offset to it.text })
            assertEquals(counts.map { it.name to it.count }, kept.counts?.map { it.name to it.count })
            // An editor that opens it shows them first.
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
            // The text is what counts: another has none kept, another file's change leaves it.
            assertEquals(null, KotlinColouring.stored(file, text.replace("size", "size + 1")), "another text")
            sources.resolve("Bag.kt").toFile().writeText(declared.replace("items", "things"))
            assertTrue(KotlinColouring.stored(file, text) != null, "another file of the module changed")
            KotlinColouring.forget(document)
            // The project opened again, the file kept last is made ready, and what is analysed over that is the same.
            assertEquals(file, ditto.ide.code.kotlin.StoredMarks.last(sources))
            sources.resolve("Bag.kt").toFile().writeText(declared)
            KotlinColouring.ready(sources, sources)
            val after = KotlinColouring.colour(document, file, text, sources, emptyMap())
            assertEquals(analysed.lines.lines.map { it?.toList() }, after.lines.lines.map { it?.toList() }, "the colours over what was made ready")
            assertEquals(analysed.problems.map { it.message }, after.problems.map { it.message })
            KotlinColouring.forget(document)
        } finally {
            KotlinColouring.keptIn = keptIn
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

    /**
     * How long an analysis takes on a game's sources (`-Pditto.ide.bench=true`; the game is
     * `ditto.ide.bench.corpus`, else the Tetris sample's): the first, which makes the compiler's environment, and later
     * ones, as each pause in typing starts one.
     */
    @Test
    fun analysisTime() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench") == "true")
        val sources = Path.of(System.getProperty("ditto.ide.bench.corpus") ?: "D:/dittocode-projects/tetris/src")
        Assumptions.assumeTrue(Files.isDirectory(sources))
        val files = Files.walk(sources).use { paths -> paths.filter { it.extension == "kt" }.toList() }
        val classpath = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
        val all = files.map { KotlinAnalysis.Source(it.fileName.toString(), it.readText().replace("\r\n", "\n")) }
        val target = all.maxBy { it.text.length }
        KotlinAnalysis(classpath).use { analysis ->
            repeat(6) { round ->
                val started = System.nanoTime()
                val resolved = analysis.analyse(target, all - target)!!
                val analysed = System.nanoTime()
                val marks = KotlinColours.marks(resolved)
                val done = System.nanoTime()
                println(
                    "round $round: %d files, %d lines; analysis %.0f ms (%s), marks %.1f ms, %d marks, %d diagnostics".format(
                        all.size, all.sumOf { it.text.count { c -> c == '\n' } }, (analysed - started) / 1e6, analysis.timings, (done - analysed) / 1e6, marks.size, resolved.diagnostics.size,
                    ),
                )
            }
            // Memory after many analyses, as many pauses in typing make: what each leaves behind must not add up.
            fun used(): Long {
                repeat(3) { System.gc() }
                return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } / (1 shl 20)
            }
            val before = used()
            val times = LongArray(150)
            repeat(150) {
                val started = System.nanoTime()
                analysis.analyse(target, all - target)
                times[it] = System.nanoTime() - started
            }
            val after = used()
            times.sort()
            println("heap after 6 analyses %d MB, after 150 more %d MB; those took p50 %.0f ms, p90 %.0f ms".format(before, after, times[75] / 1e6, times[135] / 1e6))
            System.getProperty("ditto.ide.bench.histogram")?.let {
                val jcmd = Path.of(System.getProperty("java.home"), "bin", "jcmd").toString()
                val out = ProcessBuilder(jcmd, ProcessHandle.current().pid().toString(), "GC.class_histogram").redirectErrorStream(true).start().inputStream.bufferedReader().readText()
                println(out.lines().take(45).joinToString("\n"))
            }
            assertTrue(after - before < 64, "150 analyses kept ${after - before} MB")
        }
    }
}
