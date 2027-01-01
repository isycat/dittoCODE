package ditto.ide.code.kotlin

import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The analysis behind Kotlin's colours: what it keeps from one to the next, and that it can be stopped anywhere. */
class KotlinColouringAnalysisTest {
    /** An analysis first asked for by a thread with no class loader, as the native program's are, has one to load by. */
    @Test
    fun theAnalysisThreadHasAClassLoaderWhoeverStartsIt() {
        var made: Thread? = null
        Thread { made = analysisThreads.newThread {} }.apply { contextClassLoader = null; start(); join() }
        assertEquals(KotlinColouring::class.java.classLoader, made!!.contextClassLoader)
    }

    /** A call an anonymous object makes on itself is coloured, as any other: its class has no name to look it up by. */
    @Test
    fun aCallAnAnonymousObjectMakesOnItselfIsColoured() {
        val source = "package game\n\ninterface Walker { fun step() = Unit; fun walk() }\n\nval walker = object : Walker {\n    override fun walk() { step(); rest { step() } }\n    fun rest(then: () -> Unit) = then()\n}\n"
        SharedTestAnalysis.use(KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() }) { analysis ->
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
        val fresh = SharedTestAnalysis.use(classpath) { analysis -> KotlinColours.marks(analysis.analyse(target(2), others)!!).map { Triple(it.start, it.end, it.key) } }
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
            val document = TestDocuments.next()
            val asking = kotlinx.coroutines.CoroutineScope(window + kotlinx.coroutines.Job())
            val colouring = launch(kotlinx.coroutines.Dispatchers.IO) { KotlinColouring.colour(document, file, text, sources, emptyMap()) }
            val other = TestDocuments.next()
            repeat(20) {
                asking.launch { KotlinColouring.uses(file, text, text.indexOf("made"), sources, emptyMap()) }
                asking.launch { KotlinColouring.colour(other, file, text, sources, emptyMap()) }
            }
            closed = true
            asking.cancel()
            colouring.join()
            val counts = kotlinx.coroutines.withTimeout(60_000) {
                var counts: List<KotlinUsageCount>? = null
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
     * What a file's analysis and count gave is kept beside its project (StoredMarks), and given for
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
            val document = TestDocuments.next()
            val analysed = KotlinColouring.colour(document, file, text, sources, emptyMap())
            assertTrue(analysed.hints.isNotEmpty() && analysed.problems.any { it.error }, "there are hints and an error")
            var counts: List<KotlinUsageCount>? = null
            // Another test's editor may stop a count, as any colouring does.
            while (counts == null) counts = KotlinColouring.usageCounts(file, text, sources, emptyMap())
            val kept = KotlinColouring.stored(file, text)!!
            assertTrue(Files.list(sources.resolve(".${toolkit.files.Product.id}/cache/kotlin-marks")).use { files -> files.map { it.fileName.toString() }.sorted().toList() }.let { it.size == 2 && it.last() == "last" }, "beside the project, one file, and which was last")
            val fresh = SharedTestAnalysis.use(KotlinColouring.classpath().map { it.toAbsolutePath().normalize().toFile() }) { analysis ->
                val resolved = analysis.analyse(KotlinAnalysis.Source("Use.kt", text), listOf(KotlinAnalysis.Source("Bag.kt", declared)))!!
                KotlinColours.byLine(text, KotlinColours.marks(resolved, problems = { it.severity != org.jetbrains.kotlin.diagnostics.Severity.ERROR }))
            }
            assertEquals(fresh.map { it?.toList() }, kept.lines.lines.map { it?.toList() }, "the kept colours are a fresh analysis', its errors left out")
            assertEquals(analysed.hints.map { it.offset to it.text }, kept.hints.map { it.offset to it.text })
            assertEquals(counts.map { it.name to it.count }, kept.counts?.map { it.name to it.count })
            // The text is what counts: another has none kept, another file's change leaves it.
            assertEquals(null, KotlinColouring.stored(file, text.replace("size", "size + 1")), "another text")
            sources.resolve("Bag.kt").toFile().writeText(declared.replace("items", "things"))
            assertTrue(KotlinColouring.stored(file, text) != null, "another file of the module changed")
            KotlinColouring.forget(document)
            // The project opened again, the file kept last is made ready, and what is analysed over that is the same.
            assertEquals(file, StoredMarks.last(sources))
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
