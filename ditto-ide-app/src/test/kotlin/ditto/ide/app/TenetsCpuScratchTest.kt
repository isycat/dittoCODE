package ditto.ide.app

import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertNotNull

/** Scratch (not landed): the tenets file opened with its web picture reachable, its CPU over 10 s at rest, by thread. */
class TenetsCpuScratchTest {
    @Test
    fun cpuAtRestWithThePictureReachable() {
        val directory = Files.createTempDirectory("tenets")
        val text = assertNotNull(TenetsCpuScratchTest::class.java.getResource("/markdown/project-tenets.md")).readText()
        val tenets = directory.resolve("project-tenets.md").also { it.writeText(text) }
        val workspace = IdeTestWindow(directory)
        val threads = java.lang.management.ManagementFactory.getThreadMXBean()
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            workspace.open(tenets)
            val document = assertNotNull(workspace.front)
            for (mode in listOf(ditto.ide.MarkdownMode.LIVE, ditto.ide.MarkdownMode.PREVIEW)) {
                document.markdownMode = mode
                // The picture in view, as she scrolls to it: 5 s to read it from the web and settle.
                // The caret on the block after it: on the picture's own line the live view shows its markup instead.
                document.editor.selectOne(document.editor.buffer.placeOf(text.indexOf("![lazy")))
                repeat(30) { Thread.sleep(16); scene.frames(1) }
                document.editor.selectOne(document.editor.buffer.placeOf(text.indexOf("\n\n", text.indexOf("![lazy")) + 2))
                repeat(300) { Thread.sleep(16); scene.frames(1) }
                val changed = java.util.concurrent.atomic.AtomicInteger()
                val watching = androidx.compose.runtime.snapshots.Snapshot.registerApplyObserver { objects, _ ->
                    if (objects.any { "ImageBitmap" in it.toString() }) changed.incrementAndGet()
                }
                val before = threads.allThreadIds.associateWith { threads.getThreadCpuTime(it) }
                val process = ProcessHandle.current().info().totalCpuDuration().get().toNanos()
                val wall = System.nanoTime()
                var asked = 0
                // As the host's scheduler runs them: a frame only where one is asked for, at most one a refresh.
                // The scene's time follows the wall clock, as the app's does: its delays (the picture's frame times) end
                // whether or not a frame is drawn.
                var pending = 0L
                var last = System.nanoTime()
                repeat(600) {
                    Thread.sleep(16)
                    val now = System.nanoTime()
                    pending += now - last
                    last = now
                    ditto.ide.code.onUi { scene.dispatcher.runQueued(); scene.dispatcher.advanceTo(scene.time + pending); scene.dispatcher.runQueued() }
                    if (scene.wantsFrame) {
                        asked++
                        scene.render(pending).close()
                        pending = 0
                    }
                }
                watching.dispose()
                val seconds = (System.nanoTime() - wall) / 1e9
                val cpu = (ProcessHandle.current().info().totalCpuDuration().get().toNanos() - process) / 1e9
                val busiest = threads.allThreadIds.map { id -> id to (threads.getThreadCpuTime(id) - (before[id] ?: 0L)) }
                    .sortedByDescending { it.second }.take(6)
                    .joinToString { (id, ns) -> "${threads.getThreadInfo(id)?.threadName}=${ns / 1_000_000} ms" }
                println("tenets $mode: ${"%.1f".format(seconds)} s at rest, process CPU ${"%.2f".format(cpu)} s (${"%.0f".format(100 * cpu / seconds)}% of a core), $asked of 600 frames asked, ${changed.get()} picture frames; busiest: $busiest")
            }
        }
        workspace.close()
    }
}
