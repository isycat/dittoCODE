package ditto.ide

/** The web, as far as the IDE reaches it: the images of a Markdown document. Read off the interface's thread. */
object WebFetch {
    /** What [url] (http or https) answers with, redirects followed; null where it does not answer 200 or cannot be reached. */
    suspend fun bytes(url: String): ByteArray? = readWeb(url, timeoutMillis = 20_000)
}

/**
 * What [url] answers with 200, within [timeoutMillis]; null where it answers otherwise, or not at all. In a page, null too where
 * the site lets no other site's page read it (CORS). On the desktop it blocks: never on the interface's thread.
 */
internal expect suspend fun readWeb(url: String, timeoutMillis: Int): ByteArray?

/**
 * A map whose keys it holds weakly: an entry goes once nothing else holds its key. Keys are the ones that have no equality of their own: told apart as the platform tells objects apart. Used
 * from one thread at a time (the interface's).
 */
expect class WeakKeyMap<K : Any, V : Any>() {
    operator fun get(key: K): V?

    operator fun set(key: K, value: V)
}

/** [key]'s value, made by [make] and kept where it has none. */
inline fun <K : Any, V : Any> WeakKeyMap<K, V>.getOrPut(key: K, make: () -> V): V = get(key) ?: make().also { set(key, it) }
