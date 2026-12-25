package ditto.ide.app

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.NoInline
import kotlin.native.OsFamily
import kotlin.native.Platform
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

/**
 * On Windows, has Kotlin's garbage collector start its finalizer thread now, while the program has no other threads.
 * It otherwise does so in the first collection that finds something to finalize, soon after the start, and that could
 * stop the whole program for good (Kotlin 2.4.21, CODE-56; about 1 start in 1,000 with two programs at once):
 * - an ending thread runs its destructors under winpthreads' one global lock, and the runtime's waits there for the lock
 *   of all workers;
 * - a thread that gives a worker a job holds that lock while it pauses, as the heap has outgrown its target, until the
 *   next collection is done;
 * - the collector doesn't get to it: it is in pthread_create for the finalizer thread, which needs winpthreads' lock.
 *
 * The thread stays for the whole run, so once is enough. Call it before anything starts a thread; it takes under a
 * millisecond. False if the collection left the object it was to find, so that no thread was started.
 */
@OptIn(ExperimentalNativeApi::class)
internal fun startFinalizerThread(): Boolean {
    if (Platform.osFamily != OsFamily.WINDOWS) return true
    return finalizeOne()
}

@OptIn(ExperimentalNativeApi::class, NativeRuntimeApi::class)
internal fun finalizeOne(): Boolean {
    val dropped = drop()
    GC.collect()
    return dropped.get() == null
}

/** An object that nothing holds and that the collector has to finalize, as a weak reference was made to it. In a function of its own: the caller's stack would still hold it. */
@OptIn(ExperimentalNativeApi::class)
@NoInline
private fun drop(): WeakReference<Any> = WeakReference(Any())
