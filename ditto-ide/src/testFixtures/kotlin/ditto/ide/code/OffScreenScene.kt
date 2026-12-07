package ditto.ide.code

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Image

/**
 * A Compose scene drawn off the screen, as tests and measures draw one: made, drawn and sent input on AWT's event
 * thread, as a window is ([onUi]), whichever thread calls, its coroutines run there too ([SceneDispatcher]), so it
 * measures, lays out and draws on that thread alone.
 */
class OffScreenScene(width: Int, height: Int, density: Float = 1f, content: @Composable () -> Unit = {}) : AutoCloseable {
    private val dispatcher = onUi { SceneDispatcher() }
    private val scene = onUi { ImageComposeScene(width, height, Density(density), dispatcher, content) }

    /** Draws a frame at [nanoTime], having run what other threads resumed since the last. */
    fun render(nanoTime: Long = 0): Image = onUi {
        dispatcher.runQueued()
        val image = scene.render(nanoTime)
        dispatcher.runQueued()
        image
    }

    /**
     * Draws frames, each at the time [frameTime] gives, until [done], as [waitFor] waits, failing naming [what] where it
     * has not after [limitSeconds].
     */
    fun renderUntil(what: String, frameTime: () -> Long, limitSeconds: Long = 120, done: () -> Boolean) =
        waitFor(what, limitSeconds, step = { render(frameTime()) }, done = done)

    fun setContent(content: @Composable () -> Unit) = onUi { scene.setContent(content) }

    fun sendKeyEvent(event: KeyEvent): Boolean = onUi { scene.sendKeyEvent(event) }

    fun sendPointerEvent(eventType: PointerEventType, position: Offset, scrollDelta: Offset = Offset(0f, 0f)) =
        onUi { scene.sendPointerEvent(eventType, position, scrollDelta = scrollDelta) }

    override fun close() = onUi { scene.close() }
}
