package ditto.ide.schema

import ditto.ide.readWeb

/** What [readingWeb] read, until it is asked for: each address's text, null where it could not be had. */
private val read = HashMap<String, String?>()

/** The address last asked for that was not read yet. */
private var wanted: String? = null

/** Stops what needs a text a page can't wait for: [readingWeb] reads it and starts the work again. */
private class NotReadYet(url: String) : Exception("$url is not read yet")

internal actual fun downloadText(url: String): String? {
    if (url in read) return read.remove(url)
    wanted = url
    throw NotReadYet(url)
}

actual suspend fun <T> readingWeb(block: () -> T): T {
    while (true) {
        wanted = null
        // The work may have taken the stop for a schema that can't be read, and gone on without it.
        val done = runCatching(block)
        val url = wanted ?: return done.getOrThrow()
        // SchemaStore's old address only sends on to its new one, which a browser doesn't follow for a page of another site.
        read[url] = readWeb(url.replace("https://json.schemastore.org/", "https://www.schemastore.org/"), timeoutMillis = 10_000)?.decodeToString()
    }
}
