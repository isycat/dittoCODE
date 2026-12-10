package ditto.ide.yaml

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.assertEquals

/**
 * Times YAML's fold regions on a generated giant file (`-Pditto.ide.bench=true`, giant.yaml from `ditto.ide.bench.giant`):
 * read whole on one thread, and in parts side by side from a string and from a buffer's lines; three runs, in a fresh
 * thread (a test's own thread would run the parts in JUnit's pool).
 */
class YamlFoldingBenchmark {
    @Test
    fun giantFile() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench") == "true", "measures run when asked (-Pditto.ide.bench=true)")
        val text = Path.of(System.getProperty("ditto.ide.bench.giant")).resolve("giant.yaml").readText()
        val lines = ditto.ide.code.LinesText(ditto.ide.code.TextBuffer(text).snapshot(), text.length)
        Thread {
            repeat(3) {
                fun <T> timed(name: String, run: () -> T): T {
                    val start = System.nanoTime()
                    return run().also { println("YAML folds, $name: ${(System.nanoTime() - start) / 1_000_000} ms") }
                }
                val whole = timed("whole") { YamlFolding.regions(text, 4096, parts = 0) }
                assertEquals(whole, timed("in parts") { YamlFolding.regions(text) })
                assertEquals(whole, timed("in parts, from lines") { YamlFolding.regions(lines) })
            }
        }.apply {
            var failure: Throwable? = null
            setUncaughtExceptionHandler { _, e -> failure = e }
            start()
            join()
            failure?.let { throw it }
        }
    }
}
