package ditto.ide.code

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import toolkit.ui.EditorTheme
import ditto.ide.slang.SlangLanguage
import org.junit.jupiter.api.Assumptions
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import org.junit.jupiter.api.Test

/**
 * Measures code editing off the screen at 1920 × 1080: opening a file, a key typed until the frame that shows it is
 * drawn, a wheel notch until its frame is drawn, and colouring the whole file, for the code view, on a shader repeated
 * to about 10,000 lines and ten times that. Each frame includes reading the image back, which an empty frame
 * measures alone. Runs only when asked: `-Pditto.ide.bench=true`.
 */
class CodeBenchmark {
    private val corpus: String = run {
        val shader = checkNotNull(javaClass.getResource("/slang/foliage_material.slang")) { "no shader to measure on" }.readText().replace("\r\n", "\n")
        (1..13).joinToString("\n") { shader }
    }

    private fun timesOf(samples: List<Long>): String {
        val sorted = samples.sorted()
        fun at(q: Double) = sorted[((sorted.size - 1) * q).toInt()] / 1e6
        return "p50 %.2f ms, p90 %.2f ms, p99 %.2f ms, max %.2f ms".format(at(0.5), at(0.9), at(0.99), sorted.last() / 1e6)
    }

    private class Run(val scene: OffScreenScene, var time: Long = 0) {
        fun frame(): Long {
            val start = System.nanoTime()
            time += 16_666_667
            scene.render(time).close()
            return System.nanoTime() - start
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun typed(scene: OffScreenScene, c: Char) {
        val native = java.awt.event.KeyEvent(java.awt.Canvas(), java.awt.event.KeyEvent.KEY_TYPED, 0, 0, java.awt.event.KeyEvent.VK_UNDEFINED, c)
        scene.sendKeyEvent(KeyEvent(Key(0), KeyEventType.Unknown, c.code, nativeEvent = native))
    }

    /** Opens, types and scrolls in [content] of [text], returning what it measured. */
    private fun measure(label: String, text: String, samples: Int, length: () -> Int, content: (OffScreenScene) -> Unit, place: () -> Unit): String {
        val lines = text.count { it == '\n' } + 1
        val out = StringBuilder("$label, $lines lines:\n")
        try {
            measureInto(out, samples, length, content, place)
        } catch (failure: Throwable) {
            out.append("  failed: $failure\n")
        }
        return out.toString()
    }

    private fun measureInto(out: StringBuilder, samples: Int, length: () -> Int, content: (OffScreenScene) -> Unit, place: () -> Unit) {
        // Opening: from the content set to its first frame drawn; twice, the second warm.
        repeat(2) { round ->
            val start = System.nanoTime()
            val scene = OffScreenScene(1920, 1080, 1.5f) {}
            content(scene)
            val run = Run(scene)
            run.frame()
            val opened = System.nanoTime() - start
            if (round == 1) out.append("  open: %.1f ms\n".format(opened / 1e6))
            if (round == 1) {
                run.frame()
                place()
                repeat(5) { run.frame() }
                // Keys: each typed, then the frame showing it.
                val keys = ArrayList<Long>()
                val before = length()
                repeat(10) { typed(scene, 'x'); run.frame() }
                repeat(samples) { i ->
                    val start2 = System.nanoTime()
                    typed(scene, "abc def;"[i % 8])
                    run.frame()
                    keys += System.nanoTime() - start2
                }
                // Each key must have reached the text, or the measure says nothing.
                out.append("  key to frame: ${timesOf(keys)} (${length() - before} of ${samples + 10} keys reached the text)\n")
                // The wheel: a notch, then its frame.
                val wheel = ArrayList<Long>()
                repeat(samples) { i ->
                    val start3 = System.nanoTime()
                    scene.sendPointerEvent(PointerEventType.Scroll, Offset(900f, 500f), scrollDelta = Offset(0f, if (i % 40 < 20) 1f else -1f))
                    run.frame()
                    wheel += System.nanoTime() - start3
                }
                out.append("  wheel to frame: ${timesOf(wheel)}\n")
                val idle = ArrayList<Long>()
                repeat(60) { idle += run.frame() }
                out.append("  frame with nothing changed: ${timesOf(idle)}\n")
            }
            scene.close()
        }
    }

    @Test
    fun measureEditing() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench") == "true", "measures run when asked (-Pditto.ide.bench=true)")
        val report = StringBuilder()
        val empty = OffScreenScene(1920, 1080, 1.5f) { Box(Modifier.fillMaxSize()) }
        val run = Run(empty)
        repeat(30) { run.frame() }
        report.append("An empty frame read back: ${timesOf((1..100).map { run.frame() })}\n\n")
        empty.close()

        for (scale in listOf(1, 10)) {
            val text = (1..scale).joinToString("\n") { corpus }
            // Colouring the whole text, the code view's way.
            val highlight = (1..5).map {
                val buffer = TextBuffer(text)
                val start = System.nanoTime()
                Highlighter(buffer, SlangLanguage.lexer()).readUpTo(buffer.lineCount - 1)
                System.nanoTime() - start
            }
            report.append("Colouring every line (code view): ${"%.1f".format(highlight.min() / 1e6)} ms best of 5\n")

            val editor = CodeEditor(text, SlangLanguage)
            report.append(
                measure("Code view", text, 200, { editor.buffer.length }, { scene -> scene.setContent { EditorTheme { CodeView(editor, Themes.DITTO_DARK, Modifier.fillMaxSize(), focusRequester = focus) } } }) {
                    focus.requestFocus()
                    editor.selectOne(Place(editor.buffer.lineCount / 2, 0))
                    editor.reveal(centre = true)
                },
            )
            // Word wrap on, every three lines joined so that most take two to four rows.
            val long = text.lines().chunked(3).joinToString("\n") { it.joinToString(" ") }
            val wrapped = CodeEditor(long, SlangLanguage).also { it.wrap = true }
            report.append(
                measure("Code view wrapped", long, 200, { wrapped.buffer.length }, { scene -> scene.setContent { EditorTheme { CodeView(wrapped, Themes.DITTO_DARK, Modifier.fillMaxSize(), focusRequester = focus) } } }) {
                    focus.requestFocus()
                    wrapped.selectOne(Place(wrapped.buffer.lineCount / 2, 0))
                    wrapped.reveal(centre = true)
                },
            )
            report.append("  rows: ${(wrapped.rows as Rows).total} for ${wrapped.buffer.lineCount} lines\n")
            // The rows found again after a key, alone: a character typed in the middle, and a line split there.
            val rows = WrapRows(wrapped.buffer, 120).also { it.total }
            val middle = Place(wrapped.buffer.lineCount / 2, 0)
            fun timed(edit: () -> Unit) = (1..200).map { edit(); val start = System.nanoTime(); rows.total; System.nanoTime() - start }
            report.append("  rows after a character: ${timesOf(timed { wrapped.buffer.replace(middle, middle, "x") })}\n")
            report.append("  rows after a line split: ${timesOf(timed { wrapped.buffer.replace(middle, middle, "\n") })}\n")
            report.append('\n')
        }
        println(report)
        System.getProperty("ditto.ide.bench.out")?.let { Path.of(it).also { p -> p.parent.createDirectories() }.writeText(report.toString()) }
    }

    private val focus = androidx.compose.ui.focus.FocusRequester()
}
