package ditto.ide.schema

import ditto.ide.interruptible

internal actual fun downloadText(url: String): String? = toolkit.shell.Web.get(url, timeoutMillis = 10_000)?.decodeToString()

actual suspend fun <T> readingWeb(block: () -> T): T = interruptible(block)
