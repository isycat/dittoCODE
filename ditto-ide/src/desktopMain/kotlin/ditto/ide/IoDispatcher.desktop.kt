package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlin.coroutines.CoroutineContext

actual val ioDispatcher: CoroutineDispatcher get() = Dispatchers.IO

internal actual val canWait: Boolean get() = true

internal actual fun <T> runBlockingDesktop(
    context: CoroutineContext,
    block: suspend CoroutineScope.() -> T,
): T = kotlinx.coroutines.runBlocking(context, block)
