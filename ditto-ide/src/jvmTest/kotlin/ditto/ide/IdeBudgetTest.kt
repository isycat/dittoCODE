package ditto.ide

import kotlinx.coroutines.runBlocking
import ditto.ide.code.kotlin.KotlinAnalysis
import ditto.ide.code.kotlin.KotlinColouring
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The IDE's measured targets for Kotlin (docs/ide-performance.md): how long analysing a module's file, completing after
 * a dot and finding a declaration's usages take once warm, on a module of dittoCODE's own code (dittoCODE-api and
 * dittoCODE-composition, 18 files, 3,176 lines, kept as test resources so the measure does not move as they do).
 * Timed, so it runs alone in the daily suite's timing budgets (`timingBudgetTests` in the root build), never per change.
 * Each prints its time beside its target; where the target is not met yet (docs/ide-performance.md lists which), it
 * fails only past its ceiling, the time measured as the target was written with room for the machine, so it holds what
 * has been reached and never hides how far the target is.
 */
class IdeBudgetTest {
    private val module: Path = copyModule()
    private val store: Path = module.resolve("dittocode/composition/CompositionStore.kt")
    private val text: String = store.readText()

    private fun copyModule(): Path {
        val root = Files.createTempDirectory("ditto-ide-budget")
        val listed = IdeBudgetTest::class.java.getResource("/benchmark/module/files.txt")!!.readText().lines().filter { it.isNotBlank() }
        for (name in listed) {
            val to = root.resolve(name)
            Files.createDirectories(to.parent)
            IdeBudgetTest::class.java.getResourceAsStream("/benchmark/module/$name")!!.use { Files.copy(it, to) }
        }
        return root
    }

    private fun others(): List<KotlinAnalysis.Source> = Files.walk(module).use { files ->
        files.filter { it.extension == "kt" && it != store }.sorted().map { KotlinAnalysis.Source(it.fileName.toString(), it.readText()) }.toList()
    }

    /**
     * The middle and the 90th percentile of [runs] timings of [block], in milliseconds, after [warm] untimed. Each run is
     * given a line of its own to add to the text, as an edit before each does: of a text analysed already the analysis is kept.
     */
    private fun timed(warm: Int, runs: Int, block: (String) -> Unit): Pair<Double, Double> {
        repeat(warm) { block("\n// warm $it\n") }
        val times = (1..runs).map {
            val started = System.nanoTime()
            block("\n// edit $it\n")
            (System.nanoTime() - started) / 1e6
        }.sorted()
        return times[runs / 2] to times[(runs * 9) / 10 - 1]
    }

    @Test
    fun analysingAFileOfTheModule() {
        val stdlib = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map { Path.of(it) }
            .filter { it.fileName.toString().matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }.map { it.toFile() }
        val others = others()
        val first = System.nanoTime()
        KotlinAnalysis(stdlib).use { analysis ->
            assertNotNull(analysis.analyse(KotlinAnalysis.Source(store.fileName.toString(), text), others))
            val firstMs = (System.nanoTime() - first) / 1e6
            val (median, p90) = timed(WARM, RUNS) { edit -> analysis.analyse(KotlinAnalysis.Source(store.fileName.toString(), text + edit), others) }
            println("ide budget: analysing CompositionStore.kt (1,208 lines) with its module: first in this JVM %.0f ms, warm median %.0f ms, p90 %.0f ms (target %d ms, ceiling %d ms); last: %s".format(firstMs, median, p90, ANALYSIS_TARGET_MS, ANALYSIS_CEILING_MS, analysis.timings))
            assertTrue(median <= ANALYSIS_CEILING_MS, "a warm analysis of the file takes $median ms, over its ceiling of $ANALYSIS_CEILING_MS ms")
        }
    }

    @Test
    fun completingAfterADot() = runBlocking {
        val at = text.indexOf('\n', text.indexOf("fun objectsNear(")) + 1
        val typed = text.substring(0, at) + "        grid.\n" + text.substring(at)
        val offset = at + "        grid.".length
        var offered = 0
        val (median, p90) = timed(WARM, RUNS) { edit -> runBlocking { offered = KotlinColouring.complete(store, typed + edit, offset, offset, module, emptyMap()).size } }
        println("ide budget: completion after `grid.` in CompositionStore.kt: $offered offers, warm median %.0f ms, p90 %.0f ms (target %d ms, ceiling %d ms)".format(median, p90, COMPLETION_TARGET_MS, COMPLETION_CEILING_MS))
        assertTrue(offered > 0, "completion offered nothing")
        assertTrue(median <= COMPLETION_CEILING_MS, "completion after a dot takes $median ms, over its ceiling of $COMPLETION_CEILING_MS ms")
    }

    @Test
    fun findingADeclarationsUsages() = runBlocking {
        // The store's class, which the module's other files use.
        val offset = text.indexOf("class CompositionStore(") + "class ".length
        var found = 0
        val (median, p90) = timed(WARM, RUNS) { edit -> runBlocking { found = KotlinColouring.uses(store, text + edit, offset, module, emptyMap(), exact = true)!!.byFile.values.sumOf { it.size } } }
        println("ide budget: Find Usages of `CompositionStore` across the module: $found found, warm median %.0f ms, p90 %.0f ms (target %d ms, ceiling %d ms)".format(median, p90, USAGES_TARGET_MS, USAGES_CEILING_MS))
        assertTrue(found > 1, "Find Usages found $found")
        assertTrue(median <= USAGES_CEILING_MS, "Find Usages takes $median ms, over its ceiling of $USAGES_CEILING_MS ms")
    }

    private companion object {
        const val WARM = 10
        const val RUNS = 20

        // Targets (docs/ide-performance.md): a tenth of a second for each, what a person reads as at once. Ceilings:
        // the 4-core cloud machine's medians on 12-22, each run after an edit (451 to 531, 181 and 110 ms), with half
        // again for the analysis, whose times vary most from run to run, and twice for the others.
        const val ANALYSIS_TARGET_MS = 100
        const val ANALYSIS_CEILING_MS = 800
        const val COMPLETION_TARGET_MS = 100
        const val COMPLETION_CEILING_MS = 360
        const val USAGES_TARGET_MS = 100
        const val USAGES_CEILING_MS = 220
    }
}
