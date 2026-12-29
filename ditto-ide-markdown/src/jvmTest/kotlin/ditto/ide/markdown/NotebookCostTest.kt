package ditto.ide.markdown

import androidx.compose.ui.Modifier
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Themes
import ditto.ide.code.onUi
import org.junit.jupiter.api.Test
import java.lang.management.ManagementFactory
import kotlin.test.assertTrue

/**
 * A Markdown document whose code blocks can run costs, until one is run, what the same document costs where none can:
 * counted in the bytes the interface's thread allocates, which a busy machine does not change as it does times, as the
 * document opens, is typed in and is scrolled. Work or an object more for each block, node or key shows in them.
 */
class NotebookCostTest {
    private val text = (1..BLOCKS).joinToString("\n") { "## Part $it\n\nThe text of part $it.\n\n```kotl\nval a$it = $it\nprintln(a$it + 1)\n```\n" }
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun allocated(): Long = onUi { threads.currentThreadAllocatedBytes }

    /** What each step allocates, in bytes: opening, typing, scrolling. */
    private fun costs(live: Boolean, notebook: Boolean): LongArray {
        val editor = CodeEditor(text, MarkdownLanguage)
        val read = MarkdownViewState()
        val at = ArrayList<Long>()
        at += allocated()
        CodeScene(editor, Themes.DITTO_DARK, 900, 1000, content = { focus ->
            val cells = androidx.compose.runtime.remember { if (notebook) Notebook(editor) else null }
            if (live) MarkdownLive(editor, Themes.DITTO_DARK, Modifier, focusRequester = focus, cells = cells) else MarkdownView(text, Themes.DITTO_DARK, state = read, cells = cells)
        }).use { scene ->
            // The preview reads its text off the thread.
            if (!live) scene.renderAsWorkComes("the preview") { read.document != null }
            scene.frames(4)
            at += allocated()
            if (live) {
                onUi { editor.selectOne(editor.buffer.placeOf(text.indexOf("The text of part 2.") + 5)) }
                repeat(20) { scene.type("a"); scene.frames(1) }
            }
            at += allocated()
            repeat(40) { scene.wheel(3f); scene.frames(1) }
            at += allocated()
        }
        return LongArray(at.size - 1) { at[it + 1] - at[it] }
    }

    private fun compare(live: Boolean) {
        // By turns, so what warms up over the rounds warms up for both; the least of each is what it needs.
        val without = ArrayList<LongArray>()
        val with = ArrayList<LongArray>()
        fun round() {
            without += costs(live, notebook = false)
            with += costs(live, notebook = true)
        }
        repeat(ROUNDS) { round() }
        // What other tests left running allocates on this thread too, now and then: a cost that is real is there every round.
        repeat(MORE_ROUNDS) { if (STEPS.indices.any { step -> with.minOf { it[step] } - without.minOf { it[step] } > ALLOWED }) round() }
        val said = STEPS.indices.map { step ->
            val before = without.minOf { it[step] }
            val now = with.minOf { it[step] }
            println("notebook cost: ${if (live) "live" else "preview"}, ${STEPS[step]}: $before bytes where no block can run, $now where they can")
            STEPS[step] to now - before
        }
        for ((step, more) in said) assertTrue(more <= ALLOWED, "$step a document of $BLOCKS blocks that can run allocates $more bytes more than where none can")
    }

    @Test
    fun theLiveViewCostsNoMoreUntilABlockIsRun() = compare(live = true)

    @Test
    fun thePreviewCostsNoMoreUntilABlockIsRun() = compare(live = false)

    private companion object {
        const val BLOCKS = 60
        const val MORE_ROUNDS = 10
        const val ROUNDS = 8
        val STEPS = listOf("opening", "typing in", "scrolling")

        /** What the document itself holds to be run (one object), and what two rounds of the same differ by (4 KB seen). */
        const val ALLOWED = 12_000L
    }
}
