package ditto.ide

/** The web, as far as the IDE reaches it: the images of a Markdown document, through the host's [toolkit.shell.Web]. Read off the interface's thread. */
internal object WebFetch {
    /** What [url] (http or https) answers with, redirects followed; null where it does not answer 200 or cannot be reached. */
    fun bytes(url: String): ByteArray? = toolkit.shell.Web.get(url, timeoutMillis = 20_000)
}

/**
 * A map whose keys it holds weakly: an entry goes once nothing else holds its key. Keys are the ones that have no equality of their own: told apart as the platform tells objects apart. Used
 * from one thread at a time (the interface's).
 */
internal expect class WeakKeyMap<K : Any, V : Any>() {
    operator fun get(key: K): V?

    operator fun set(key: K, value: V)
}

/** [key]'s value, made by [make] and kept where it has none. */
internal inline fun <K : Any, V : Any> WeakKeyMap<K, V>.getOrPut(key: K, make: () -> V): V = get(key) ?: make().also { set(key, it) }
