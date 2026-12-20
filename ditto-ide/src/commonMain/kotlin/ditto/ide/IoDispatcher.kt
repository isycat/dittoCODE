package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** IO-bound dispatcher: `Dispatchers.IO` on JVM/Native desktops, `Dispatchers.Default` in browsers. */
internal expect val ioDispatcher: CoroutineDispatcher

/** Runs [block] synchronously on desktop runtimes (JVM/Native); unsupported in single-threaded browsers. */
internal expect fun <T> runBlockingDesktop(
    context: CoroutineContext = EmptyCoroutineContext,
    block: suspend CoroutineScope.() -> T,
): T
