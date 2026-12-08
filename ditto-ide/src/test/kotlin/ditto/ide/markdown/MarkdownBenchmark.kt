package ditto.ide.markdown

import ditto.ide.code.OffScreenScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import toolkit.ui.EditorTheme
import ditto.ide.code.CodeEditor
import ditto.ide.code.Themes
import ditto.ide.code.languages.MarkdownLanguage
import org.junit.jupiter.api.Assumptions
import java.nio.file.Path
import kotlin.io.path.readText
import org.junit.jupiter.api.Test

/**
 * Measures Markdown off the screen at 1920 × 1080: reading the editor's own document (84 KB), and ten of it, as the
 * live view reads the text again after each key; the live view opening on it, and a key typed in a paragraph halfway
 * down until the frame showing it is drawn. Runs only when asked: `-Pditto.ide.bench=true`.
 */
class MarkdownBenchmark {
    private val document = Path.of(System.getProperty("user.dir")).resolve("src/test/resources/conformance/editor.md").readText()

    private fun timesOf(samples: List<Long>): String {
        val sorted = samples.sorted()
        fun at(q: Double) = sorted[((sorted.size - 1) * q).toInt()] / 1e6
        return "p50 %.2f ms, p90 %.2f ms, p99 %.2f ms, best %.2f ms".format(at(0.5), at(0.9), at(0.99), sorted.first() / 1e6)
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun typed(scene: OffScreenScene, c: Char) {
        val native = java.awt.event.KeyEvent(java.awt.Canvas(), java.awt.event.KeyEvent.KEY_TYPED, 0, 0, java.awt.event.KeyEvent.VK_UNDEFINED, c)
        scene.sendKeyEvent(KeyEvent(Key(0), KeyEventType.Unknown, c.code, nativeEvent = native))
    }

    @Test
    fun measureReadingAndTyping() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench") == "true", "measures run when asked (-Pditto.ide.bench=true)")
        val report = StringBuilder()
        for (scale in listOf(1, 10)) {
            val text = (1..scale).joinToString("\n") { document }
            repeat(20) { Markdown.parse(text) }
            val times = (1..50).map { val start = System.nanoTime(); Markdown.parse(text); System.nanoTime() - start }
            report.append("Reading ${text.length / 1024} KB, ${text.count { it == '\n' }} lines: ${timesOf(times)}\n")
        }
        for (scale in listOf(1, 10)) {
            val text = (1..scale).joinToString("\n") { document }
            repeat(2) { round ->
                val editor = CodeEditor(text, MarkdownLanguage)
                val focus = FocusRequester()
                val start = System.nanoTime()
                val scene = OffScreenScene(1920, 1080, 1.5f) {
                    EditorTheme { MarkdownLive(editor, Themes.DITTO_DARK, Modifier, focusRequester = focus) }
                }
                var time = 16_666_667L
                scene.render(time).close()
                val opened = System.nanoTime() - start
                try {
                    if (round == 0) return@repeat
                    report.append("Live view, ${text.length / 1024} KB:\n  open: %.1f ms\n".format(opened / 1e6))
                    focus.requestFocus()
                    // A paragraph halfway down, the caret in its first word.
                    val middle = text.indexOf("\n\nThe ", text.length / 2) + 4
                    editor.selectOne(editor.buffer.placeOf(middle))
                    repeat(10) { time += 16_666_667L; scene.render(time).close() }
                    // The thread's own time too, which other work on a busy machine does not add to.
                    val threads = java.lang.management.ManagementFactory.getThreadMXBean()
                    val cpu = ArrayList<Long>()
                    val keys = (0 until 200).map { i ->
                        val at = System.nanoTime()
                        val cpuAt = threads.currentThreadCpuTime
                        typed(scene, "abc def;"[i % 8])
                        time += 16_666_667L
                        scene.render(time).close()
                        cpu += threads.currentThreadCpuTime - cpuAt
                        System.nanoTime() - at
                    }
                    report.append("  key to frame: ${timesOf(keys)} (${editor.text.length - text.length} of 200 keys reached the text)\n")
                    report.append("  key to frame, the thread's own time: ${timesOf(cpu)}\n")
                    val idle = (0 until 60).map { val at = System.nanoTime(); time += 16_666_667L; scene.render(time).close(); System.nanoTime() - at }
                    report.append("  frame with nothing changed: ${timesOf(idle)}\n")
                } finally {
                    scene.close()
                }
            }
        }
        // The source view under a JetBrains scheme, coloured as IntelliJ colours Markdown (whole document per change).
        run {
            val editor = CodeEditor(document, MarkdownLanguage)
            val focus = FocusRequester()
            val theme = ditto.ide.code.JetBrainsSchemes.darcula
            val scene = OffScreenScene(1920, 1080, 1.5f) {
                EditorTheme { ditto.ide.code.CodeView(editor, theme, Modifier, focusRequester = focus) }
            }
            try {
                var time = 16_666_667L
                repeat(5) { time += 16_666_667L; scene.render(time).close() }
                focus.requestFocus()
                editor.selectOne(editor.buffer.placeOf(document.indexOf("\n\nThe ", document.length / 2) + 4))
                editor.reveal(centre = true)
                repeat(10) { time += 16_666_667L; scene.render(time).close() }
                val keys = (0 until 200).map { i ->
                    val at = System.nanoTime()
                    typed(scene, "abc def;"[i % 8])
                    time += 16_666_667L
                    scene.render(time).close()
                    System.nanoTime() - at
                }
                report.append("Source view, IntelliJ colouring (Darcula), ${document.length / 1024} KB:\n  key to frame: ${timesOf(keys)} (${editor.text.length - document.length} of 200 keys reached the text)\n")
            } finally {
                scene.close()
            }
        }
        println(report)
    }
}
