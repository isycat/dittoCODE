package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import toolkit.files.FileStore

/** IO-bound dispatcher: `Dispatchers.IO` on JVM/Native desktops, `Dispatchers.Default` in browsers. */
expect val ioDispatcher: CoroutineDispatcher

/**
 * What [work] answers of the machine's files (a page's: its own, which are in its memory, so nothing waits there), on the
 * calling thread.
 */
expect fun <T> filesNow(work: suspend (FileStore) -> T): T

/** The machine's files for work that reads many of them; a page's let it draw and take keys between reads. */
internal expect fun filesToRead(): FileStore

/** Whether a thread here can wait for another ([runBlockingDesktop]): everywhere but in a page. */
internal expect val canWait: Boolean

/** Runs [block] synchronously on desktop runtimes (JVM/Native); unsupported in single-threaded browsers. */
internal expect fun <T> runBlockingDesktop(
    context: CoroutineContext = EmptyCoroutineContext,
    block: suspend CoroutineScope.() -> T,
): T
