package ditto.ide.code

import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * Faces closed while a long line is still being shaped on its own thread, as the view closes them when its font
 * changes or it goes: the shaping stops, and nothing draws with a closed font (which kills the process).
 */
class FacesLifetimeTest {
    private fun faces() = CodeFaces(listOf("Source Code Pro"), 16f, ligatures = false, lineSpacing = 1.2f, lineHeightPixels = null)

    private val text = "let speed = 4.5; // sparks ".repeat(1_000)

    /** Waits until what [thread] was given before now has run: it runs its tasks in order. */
    private fun drained(thread: WorkThread) {
        val done = java.util.concurrent.CountDownLatch(1)
        thread.execute { done.countDown() }
        assertTrue(done.await(60, TimeUnit.SECONDS), "the thread went on")
    }

    @Test
    fun aLongLineStillShapingWhenItsFacesCloseStops() {
        val faces = faces()
        // The shaping thread held, the line is laid out with its pieces still to shape; then its faces close.
        val laid = holdingLongLines { LaidLine.lay(text, intArrayOf(), faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN).also { faces.close() } }
        drained(LongLines.worker)
        assertTrue(laid.pending, "it stopped with pieces unshaped")
        laid.close()
    }

    @Test
    fun aLongLineLaidOutAgainWhenItsFacesCloseLetsGo() {
        val faces = faces()
        LineLayouts().use { layouts ->
            val red = IntArray(3).also { it[1] = text.length; it[2] = 1 }
            val blue = IntArray(3).also { it[1] = text.length; it[2] = 2 }
            layouts.long(text, red, emptyList(), null) { LaidLine.lay(text, red, faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN) }
            val entered = Semaphore(0)
            val go = Semaphore(0)
            // Its new colours are laid out on their own thread; the view lets go of its layouts and faces meanwhile.
            layouts.long(text, blue, emptyList(), null) {
                entered.release()
                go.acquire()
                LaidLine.lay(text, blue, faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN)
            }
            assertTrue(entered.tryAcquire(60, TimeUnit.SECONDS))
            layouts.clear()
            faces.close()
            go.release()
            drained(LongLines.layer)
            drained(LongLines.worker)
        }
    }
}
