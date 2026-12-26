package ditto.ide.app

import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.gradle.GradleBuilds
import java.nio.file.Path
import toolkit.files.filePath
import kotlin.test.Test

/**
 * What a Kotlin file of a Gradle build does in the first seconds after it opens (IDE-31): from the frame it shows in, a
 * key typed each frame, with when each key's text shows, and when the build's model, the folds and the first analysis
 * come. Run when asked (-Pditto.ide.bench=true -Pditto.ide.bench.project=<build root> -Pditto.ide.bench.file=<path in it>).
 */
class StartInteractionBenchmark {
    @Test
    fun aKotlinFileOfAGradleBuildTakesKeysFromItsFirstFrame() {
        org.junit.Assume.assumeTrue("run when asked (-Pditto.ide.bench=true)", System.getProperty("ditto.ide.bench") == "true")
        val project = Path.of(checkNotNull(System.getProperty("ditto.ide.bench.project"))).toAbsolutePath().normalize()
        val file = project.resolve(checkNotNull(System.getProperty("ditto.ide.bench.file")))
        val reads = GradleBuilds.reads
        GradleBuilds.reads = true
        val window = IdeTestWindow()
        try { CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            val started = System.nanoTime()
            fun ms() = (System.nanoTime() - started) / 1_000_000
            window.documents.openDirectory(project.filePath)
            System.getProperty("ditto.ide.bench.delay")?.toLong()?.let { val until = System.nanoTime() + it * 1_000_000; while (System.nanoTime() < until) scene.render().close() }
            val opened = System.nanoTime()
            ditto.ide.code.onUi { window.open(file) }
            var shown = -1L
            var model = -1L
            var folds = -1L
            var analysed = -1L
            var asRead = -1L
            var keys = 0
            val lags = ArrayList<Long>()
            var waiting: Pair<Int, Long>? = null
            var slowest = 0L
            val frames = ArrayList<Long>()
            while (ms() < 240_000 && asRead < 0) {
                val at = System.nanoTime()
                scene.render().close()
                val took = (System.nanoTime() - at) / 1_000_000
                frames += took
                slowest = maxOf(slowest, took)
                val editor = window.front?.takeIf { it.file == file.filePath }?.editor
                if (editor != null) {
                    if (shown < 0) { shown = ms(); println("bench shown $shown ms") }
                    waiting?.let { (length, sent) -> if (editor.text.length > length) { lags += ms() - sent; waiting = null } }
                    if (waiting == null && keys < (System.getProperty("ditto.ide.bench.keys")?.toInt() ?: 40)) {
                        waiting = editor.text.length to ms()
                        scene.type(if (keys % 2 == 0) "x" else " ")
                        keys++
                    }
                    if (folds < 0 && editor.folds.all.isNotEmpty()) { folds = ms(); println("bench folds $folds ms, ${(System.nanoTime() - opened) / 1_000_000} ms after open") }
                }
                if (model < 0 && GradleBuilds.buildOf(file)?.model != null) { model = ms(); println("bench model $model ms") }
                if (analysed < 0 && ditto.ide.code.kotlin.KotlinFollow.analysed > 0) { analysed = ms(); println("bench first analysis given $analysed ms (${KotlinColouring.lastMillis} ms)") }
                if (asRead < 0 && model >= 0 && KotlinColouring.givenWithBuildAsRead(file)) { asRead = ms(); println("bench analysed with its model $asRead ms (${KotlinColouring.lastMillis} ms)") }
            }
            // Analyses after it, each after a key, as typing goes on: how much of the first was the JVM warming.
            repeat(System.getProperty("ditto.ide.bench.again")?.toInt() ?: 0) {
                val before = ditto.ide.code.kotlin.KotlinFollow.analysed
                scene.type("y")
                scene.renderUntil("the next analysis") { ditto.ide.code.kotlin.KotlinFollow.analysed > before }
                println("bench again ${it + 1}: ${KotlinColouring.lastMillis} ms")
            }
            System.getProperty("ditto.ide.bench.second")?.let { second ->
                val other = project.resolve(second)
                ditto.ide.code.onUi { window.open(other) }
                val at = System.nanoTime()
                var count = 0
                val took = ArrayList<Long>()
                while (count < 10) {
                    check(System.nanoTime() - at < 30_000_000_000L) { "the second file did not show in 30 s" }
                    val frame = System.nanoTime()
                    scene.render().close()
                    if (window.front?.file == other.filePath) { count++; took += (System.nanoTime() - frame) / 1_000_000 }
                }
                println("bench second file frames $took, shown after ${(System.nanoTime() - at) / 1_000_000} ms")
            }
            check(asRead >= 0) { "no analysis with the build's model in 240 s" }
            println("bench key lags ms: $lags")
            println("bench frames ${frames.size}, slowest $slowest ms, over 100 ms: ${frames.count { it > 100 }}, first 60: ${frames.take(60)}")
        } } finally {
            window.close()
            GradleBuilds.reads = reads
        }
    }
}
