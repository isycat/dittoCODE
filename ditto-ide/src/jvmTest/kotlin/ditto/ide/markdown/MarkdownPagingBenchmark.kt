package ditto.ide.markdown

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalPlatformPrefetchScheduler
import androidx.compose.ui.platform.PlatformPrefetchRequest
import androidx.compose.ui.platform.PlatformPrefetchRequestScope
import androidx.compose.ui.platform.PlatformPrefetchScheduler
import ditto.ide.code.CodeEditor
import ditto.ide.code.OffScreenScene
import ditto.ide.code.Themes
import ditto.ide.code.languages.MarkdownLanguage
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import toolkit.ui.EditorTheme
import java.awt.EventQueue
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * Page Down and Up in the Markdown live view (the editor's own document, 84 KB, 1920 × 1080), each key until the
 * frame showing the page is drawn, with the lazy list's prefetch off (as a scene with none gives) and run in the time
 * after each frame until the next is due (16.7 ms after it began), as the host's frame scheduler runs it
 * (toolkit.frames.FrameScheduler.idle). Runs only when asked: `-Pditto.ide.bench=true`.
 */
@OptIn(InternalComposeUiApi::class)
class MarkdownPagingBenchmark {
    private val document = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/editor.md").readText()

    /** Prefetch requests, run after a frame until [deadline]. */
    private class BetweenFrames : PlatformPrefetchScheduler, PlatformPrefetchRequestScope {
        private val urgent = ArrayDeque<PlatformPrefetchRequest>()
        private val later = ArrayDeque<PlatformPrefetchRequest>()
        var deadline = 0L
        var spent = 0L

        override fun availableTimeNanos() = deadline - System.nanoTime()
        override fun scheduleHighPriorityPrefetch(request: PlatformPrefetchRequest) { urgent.addLast(request) }
        override fun scheduleLowPriorityPrefetch(request: PlatformPrefetchRequest) { later.addLast(request) }

        fun run() {
            val start = System.nanoTime()
            while (availableTimeNanos() > 0) {
                val queue = if (urgent.isNotEmpty()) urgent else if (later.isNotEmpty()) later else break
                if (with(queue.first()) { execute() }) break
                queue.removeFirst()
            }
            spent += System.nanoTime() - start
        }
    }

    private fun timesOf(samples: List<Long>): String {
        val sorted = samples.sorted()
        fun at(q: Double) = sorted[((sorted.size - 1) * q).toInt()] / 1e6
        return "p50 %.2f ms, p90 %.2f ms, p99 %.2f ms, best %.2f ms".format(at(0.5), at(0.9), at(0.99), sorted.first() / 1e6)
    }

    private fun pressed(scene: OffScreenScene, key: Key, code: Int) {
        val canvas = java.awt.Canvas()
        val down = java.awt.event.KeyEvent(canvas, java.awt.event.KeyEvent.KEY_PRESSED, 0, 0, code, java.awt.event.KeyEvent.CHAR_UNDEFINED)
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, nativeEvent = down))
        val up = java.awt.event.KeyEvent(canvas, java.awt.event.KeyEvent.KEY_RELEASED, 0, 0, code, java.awt.event.KeyEvent.CHAR_UNDEFINED)
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, nativeEvent = up))
    }

    private fun paging(prefetch: BetweenFrames?): String {
        val editor = CodeEditor(document, MarkdownLanguage)
        val focus = FocusRequester()
        val scene = OffScreenScene(1920, 1080, 1.5f) {
            EditorTheme {
                if (prefetch == null) MarkdownLive(editor, Themes.DITTO_DARK, Modifier, focusRequester = focus)
                else CompositionLocalProvider(LocalPlatformPrefetchScheduler provides prefetch) {
                    MarkdownLive(editor, Themes.DITTO_DARK, Modifier, focusRequester = focus)
                }
            }
        }
        try {
            var time = 16_666_667L
            fun frame(): Long {
                val at = System.nanoTime()
                time += 16_666_667L
                scene.render(time).close()
                prefetch?.let { it.deadline = at + 16_666_667L; EventQueue.invokeAndWait(it::run) }
                return at
            }
            repeat(10) { frame() }
            focus.requestFocus()
            editor.selectOne(editor.buffer.placeOf(0))
            repeat(10) { frame() }
            prefetch?.spent = 0
            val pages = ArrayList<Long>()
            repeat(3) { round ->
                for (i in 0 until 60) {
                    val at = System.nanoTime()
                    pressed(scene, if (i < 30) Key.PageDown else Key.PageUp, if (i < 30) java.awt.event.KeyEvent.VK_PAGE_DOWN else java.awt.event.KeyEvent.VK_PAGE_UP)
                    time += 16_666_667L
                    scene.render(time).close()
                    val drawn = System.nanoTime()
                    if (round > 0) pages += drawn - at
                    prefetch?.let { it.deadline = at + 16_666_667L; EventQueue.invokeAndWait(it::run) }
                    // The key repeat's pace (30 a second): the next key a refresh later, with frames at rest between.
                    frame()
                }
            }
            return "Page Down/Up to frame: ${timesOf(pages)}" + (prefetch?.let { ", prefetch %.1f ms a key".format(it.spent / 1e6 / 180) } ?: "")
        } finally {
            scene.close()
        }
    }

    @Test
    fun measurePaging() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench") == "true", "measures run when asked (-Pditto.ide.bench=true)")
        paging(null)
        val report = "Markdown live view, ${document.length / 1024} KB:\n  no prefetch: ${paging(null)}\n  prefetch between frames: ${paging(BetweenFrames())}\n"
        println(report)
        System.getProperty("ditto.ide.bench.out")?.let { java.io.File(it).appendText(report) }
    }
}
