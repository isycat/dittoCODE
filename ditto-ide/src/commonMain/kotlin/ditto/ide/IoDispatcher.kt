package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** IO-bound dispatcher: `Dispatchers.IO` on JVM/Native desktops, `Dispatchers.Default` in browsers. */
expect val ioDispatcher: CoroutineDispatcher

/** Whether a thread here can wait for another ([runBlockingDesktop]): everywhere but in a page. */
internal expect val canWait: Boolean

/** Runs [block] synchronously on desktop runtimes (JVM/Native); unsupported in single-threaded browsers. */
internal expect fun <T> runBlockingDesktop(
    context: CoroutineContext = EmptyCoroutineContext,
    block: suspend CoroutineScope.() -> T,
): T
