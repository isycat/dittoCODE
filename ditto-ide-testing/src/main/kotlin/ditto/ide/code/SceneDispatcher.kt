package ditto.ide.code

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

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
open class SceneDispatcher : CoroutineDispatcher() {
    private val queued = ConcurrentLinkedQueue<Runnable>()

    // Released as work is queued, so a test can wait for it rather than look again and again.
    private val arrived = java.util.concurrent.Semaphore(0)

    override fun isDispatchNeeded(context: CoroutineContext) = !java.awt.EventQueue.isDispatchThread()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queued += block
        arrived.release()
    }

    /**
     * Waits, off AWT's event thread, until work was queued since it was last waited for, at most [timeoutNanos]: whether
     * any was.
     */
    fun awaitQueued(timeoutNanos: Long): Boolean {
        check(!java.awt.EventQueue.isDispatchThread()) { "waiting for a scene's work on its own thread would hold it" }
        val any = arrived.tryAcquire(timeoutNanos, java.util.concurrent.TimeUnit.NANOSECONDS)
        arrived.drainPermits()
        return any
    }

    /** Runs what was resumed from other threads, and what that resumes in turn; on AWT's event thread only. */
    fun runQueued() {
        check(java.awt.EventQueue.isDispatchThread()) { "a scene's coroutines run on AWT's event thread" }
        while (true) (queued.poll() ?: return).run()
    }
}

/**
 * A [SceneDispatcher] whose coroutines wait ([kotlinx.coroutines.delay]) on the scene's own time, which its frames set
 * ([advanceTo]), as kotlinx-coroutines-test's dispatchers do: a caret's blink, a pause before a search, end after the
 * frames that span them, however long the machine takes to draw those frames. On real time, a frame drawn late on a
 * loaded machine found the caret blinked off.
 */
@OptIn(InternalCoroutinesApi::class)
class TimedSceneDispatcher : SceneDispatcher(), Delay {
    /** The scene's time, in nanoseconds, as its last frame set it. */
    private var now = 0L

    /** What waits on the scene's time: when each is due, in the order asked. */
    private val waiting = ArrayList<Waiting>()

    private class Waiting(val due: Long, val resume: Runnable) : DisposableHandle {
        var disposed = false

        override fun dispose() {
            disposed = true
        }
    }

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val waiting = wait(timeMillis) { continuation.resume(Unit) }
        continuation.invokeOnCancellation { waiting.dispose() }
    }

    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle = wait(timeMillis, block)

    private fun wait(timeMillis: Long, resume: Runnable): Waiting = synchronized(waiting) {
        Waiting(now + timeMillis.coerceAtLeast(0) * 1_000_000L, resume).also { waiting += it }
    }

    /** Moves the scene's time to [nanos], resuming, in the order they are due, what waited until then; on AWT's event thread. */
    fun advanceTo(nanos: Long) {
        check(java.awt.EventQueue.isDispatchThread()) { "a scene's coroutines run on AWT's event thread" }
        now = maxOf(now, nanos)
        while (true) {
            val next = synchronized(waiting) {
                waiting.removeAll { it.disposed }
                waiting.filter { it.due <= now }.minByOrNull { it.due }?.also { waiting.remove(it) }
            } ?: return
            next.resume.run()
            runQueued()
        }
    }
}
