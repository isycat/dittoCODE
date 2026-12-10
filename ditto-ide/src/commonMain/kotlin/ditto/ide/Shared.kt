package ditto.ide

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * A map the interface's thread, the write thread and the file watch share: each call whole under one lock, and
 * [entries] a copy, read while the others change it.
 */
internal class Shared<K, V : Any> {
    private val lock = SynchronizedObject()
    private val map = HashMap<K, V>()

    operator fun get(key: K): V? = synchronized(lock) { map[key] }

    operator fun set(key: K, value: V) {
        synchronized(lock) { map[key] = value }
    }

    fun remove(key: K): V? = synchronized(lock) { map.remove(key) }

    fun containsKey(key: K): Boolean = synchronized(lock) { key in map }

    /** [key]'s value made [value] where it is [expected]; whether it was. */
    fun replace(key: K, expected: V, value: V): Boolean = synchronized(lock) {
        if (map[key] != expected) false else true.also { map[key] = value }
    }

    /** [key]'s value combined with [value] by [combine], or [value] where it has none; what it is now. */
    fun merge(key: K, value: V, combine: (V, V) -> V): V = synchronized(lock) {
        val now = map[key]?.let { combine(it, value) } ?: value
        map[key] = now
        now
    }

    /** [key]'s value made anew by [update], where it has one. */
    fun updateIfPresent(key: K, update: (V) -> V) {
        synchronized(lock) { map[key]?.let { map[key] = update(it) } }
    }

    /** A copy of what it holds now. */
    fun entries(): List<Pair<K, V>> = synchronized(lock) { map.map { it.key to it.value } }
}

/**
 * [text] with `%XX` escapes read as UTF-8 bytes and `+` as a space, as a link's address is decoded
 * (`application/x-www-form-urlencoded`, Java's URLDecoder); null where an escape is malformed.
 */
internal fun formDecoded(text: String): String? {
    if ('%' !in text && '+' !in text) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        when (val c = text[i]) {
            '+' -> { out.append(' '); i++ }
            '%' -> {
                val bytes = ArrayList<Byte>()
                while (i < text.length && text[i] == '%') {
                    if (i + 2 >= text.length) return null
                    val high = text[i + 1].digitToIntOrNull(16) ?: return null
                    val low = text[i + 2].digitToIntOrNull(16) ?: return null
                    bytes += ((high shl 4) or low).toByte()
                    i += 3
                }
                out.append(bytes.toByteArray().decodeToString())
            }
            else -> { out.append(c); i++ }
        }
    }
    return out.toString()
}
