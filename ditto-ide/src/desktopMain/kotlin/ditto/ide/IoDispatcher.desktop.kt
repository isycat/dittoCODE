package ditto.ide

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlin.coroutines.CoroutineContext
import toolkit.files.FileStore
import toolkit.files.systemFiles

actual val ioDispatcher: CoroutineDispatcher get() = Dispatchers.IO

actual fun <T> filesNow(work: suspend (FileStore) -> T): T = kotlinx.coroutines.runBlocking { work(systemFiles) }

internal actual fun filesToRead(): FileStore = systemFiles

internal actual val canWait: Boolean get() = true

internal actual fun <T> runBlockingDesktop(
    context: CoroutineContext,
    block: suspend CoroutineScope.() -> T,
): T = kotlinx.coroutines.runBlocking(context, block)
