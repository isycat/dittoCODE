package ditto.ide.code

import ditto.ide.code.languages.JsonChecks
import ditto.ide.toml.TomlChecks
import ditto.ide.yaml.YamlChecks
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText

/**
 * Times the problem checks on generated giant files (`-Pditto.ide.bench=true`, files from `ditto.ide.bench.giant`,
 * a directory holding giant.yaml, giant.json and giant.toml), each in a fresh thread, three runs.
 */
class GiantChecksBenchmark {
    private fun timed(name: String, run: () -> Int) {
        if (System.getProperty("ditto.ide.bench.parts") == "true" && name == "YAML") return
        if (System.getProperty("ditto.ide.bench.only")?.let { name.lowercase() in it.split(',') } == false) return
        repeat(3) {
            var found = 0
            System.gc()
            val before = live()
            peak = 0L
            val start = System.nanoTime()
            Thread { found = run() }.apply { start(); join() }
            val seconds = (System.nanoTime() - start) / 1e9
            println("$name checks: %.2f s, %d problems, %d MB live at most beyond the text".format(seconds, found, (peak - before) shr 20))
        }
    }

    @Volatile private var peak = 0L

    private fun live() = java.lang.management.ManagementFactory.getMemoryMXBean().heapMemoryUsage.used

    init {
        // The heap left after each collection: the most the check holds, near enough.
        for (gc in java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            (gc as javax.management.NotificationEmitter).addNotificationListener({ notice, _ ->
                val info = com.sun.management.GarbageCollectionNotificationInfo.from(notice.userData as javax.management.openmbean.CompositeData)
                val used = info.gcInfo.memoryUsageAfterGc.values.sumOf { it.used }
                if (used > peak) peak = used
            }, null, null)
        }
    }

    private fun only(file: Path) = System.getProperty("ditto.ide.bench.only")?.let { file.toString().substringAfterLast('.') in it.split(',') } ?: true

    /** What YAML's check holds once its text is parsed, and once it is composed as well (`-Pditto.ide.bench.parts=true`). */
    @Test
    fun measureYamlParts() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench.parts") == "true", "measures run when asked (-Pditto.ide.bench.parts=true)")
        val text = Path.of(System.getProperty("ditto.ide.bench.giant")).resolve("giant.yaml").readText()
        fun held(): Long { repeat(2) { System.gc() }; return live() shr 20 }
        val base = held()
        val tokens = ditto.ide.yaml.format.YamlParser(ditto.ide.yaml.format.LineCounter()).parse(text)
        val parsed = held() - base
        val options = ditto.ide.yaml.format.YamlComposeOptions(strict = false, uniqueKeys = true, merge = false, includeTag = true, collect = true, buffer = true)
        val docs = ditto.ide.yaml.format.YamlComposer(options).compose(tokens, text.length)
        val composed = held() - base
        println("YAML parts: parsed $parsed MB, with composed $composed MB, ${docs.size} documents, ${tokens.size} tokens")
    }

    @Test
    fun measureChecks() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench") == "true", "measures run when asked (-Pditto.ide.bench=true)")
        val dir = Path.of(System.getProperty("ditto.ide.bench.giant") ?: return)
        dir.resolve("giant.yaml").takeIf { it.exists() }?.takeIf { only(it) }?.readText()?.let { text -> timed("YAML") { YamlChecks.problems(text).size } }
        dir.resolve("giant.json").takeIf { it.exists() }?.takeIf { only(it) }?.readText()?.let { text -> timed("JSON") { JsonChecks.problems(text).size } }
        dir.resolve("giant.toml").takeIf { it.exists() }?.takeIf { only(it) }?.readText()?.let { text -> timed("TOML") { TomlChecks.problems(text).size } }
    }
}
