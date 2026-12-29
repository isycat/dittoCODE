package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext
import toolkit.files.FileStore
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

actual val ioDispatcher: CoroutineDispatcher get() = Dispatchers.Default

actual fun <T> filesNow(work: suspend (FileStore) -> T): T {
    var answer: Result<T>? = null
    work.startCoroutine(PageFiles, Continuation(EmptyCoroutineContext) { answer = it })
    return checkNotNull(answer) { "The page's files kept a caller waiting" }.getOrThrow()
}

internal actual fun filesToRead(): FileStore = Unhurried()

internal actual val canWait: Boolean get() = false

internal actual fun <T> runBlockingDesktop(
    context: CoroutineContext,
    block: suspend CoroutineScope.() -> T,
): T = error("Blocking coroutine execution is not supported in browser")
