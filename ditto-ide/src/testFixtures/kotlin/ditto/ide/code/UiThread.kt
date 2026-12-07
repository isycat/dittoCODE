package ditto.ide.code

import java.awt.EventQueue
import java.lang.reflect.InvocationTargetException

/**
 * Runs [block] on AWT's event thread, Compose's interface thread on the desktop, and gives what it gives; at once where
 * already on it. An off-screen scene is made, drawn and sent input there: Compose posts some of a scene's own work to
 * that thread whatever thread draws the scene (a layout's rectangle callbacks, which reorder the rectangles it keeps),
 * so a scene drawn on another thread has two threads changing the same layout. What [block] throws is thrown here.
 */
fun <T> onUi(block: () -> T): T {
    if (EventQueue.isDispatchThread()) return block()
    var result: Result<T>? = null
    try {
        EventQueue.invokeAndWait { result = runCatching(block) }
    } catch (failure: InvocationTargetException) {
        throw failure.cause ?: failure
    }
    return result!!.getOrThrow()
}
