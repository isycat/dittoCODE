package ditto.ide.code

import kotlinx.coroutines.CoroutineDispatcher
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/**
 * Where an off-screen scene's coroutines run: on AWT's event thread, which makes and draws the scene. Resumed there they go on at
 * once, as they would unconfined; resumed from any other thread (a Swing timer, a search on the background) they wait
 * for that thread's next [runQueued], which the scene's frames call. Compose measures, lays out and draws an owner on one thread
 * only, and a coroutine of the scene that measures (a lazy list scrolling to an item) would otherwise do so on the
 * thread that resumed it.
 *
 * AWT's event thread is whichever thread AWT runs its events on now, not the one that made the scene: AWT ends that
 * thread once it has no windows and no events, and starts another for the next event.
 */
class SceneDispatcher : CoroutineDispatcher() {
    private val queued = ConcurrentLinkedQueue<Runnable>()

    override fun isDispatchNeeded(context: CoroutineContext) = !java.awt.EventQueue.isDispatchThread()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queued += block
    }

    /** Runs what was resumed from other threads, and what that resumes in turn; on AWT's event thread only. */
    fun runQueued() {
        check(java.awt.EventQueue.isDispatchThread()) { "a scene's coroutines run on AWT's event thread" }
        while (true) (queued.poll() ?: return).run()
    }
}
