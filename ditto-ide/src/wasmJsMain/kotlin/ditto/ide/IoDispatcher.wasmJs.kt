package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext

actual val ioDispatcher: CoroutineDispatcher get() = Dispatchers.Default

internal actual val canWait: Boolean get() = false

internal actual fun <T> runBlockingDesktop(
    context: CoroutineContext,
    block: suspend CoroutineScope.() -> T,
): T = error("Blocking coroutine execution is not supported in browser")
