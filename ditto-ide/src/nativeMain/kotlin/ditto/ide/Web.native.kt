@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package ditto.ide

import kotlin.native.identityHashCode
import kotlin.native.ref.WeakReference

internal actual object WebFetch {
    // The host has no HTTP client natively yet (IDE-NATIVE-START-d serves what the JVM reaches): a web image is not read.
    actual fun bytes(url: String): ByteArray? = null
}

internal actual class WeakKeyMap<K : Any, V : Any> actual constructor() {
    private class Entry<K : Any, V : Any>(key: K, var value: V) {
        val key = WeakReference(key)
    }

    private val buckets = HashMap<Int, MutableList<Entry<K, V>>>()
    private var count = 0
    private var pruneAt = 64

    actual operator fun get(key: K): V? = buckets[key.identityHashCode()]?.firstOrNull { it.key.get() === key }?.value

    actual operator fun set(key: K, value: V) {
        val bucket = buckets.getOrPut(key.identityHashCode()) { ArrayList(1) }
        val entry = bucket.firstOrNull { it.key.get() === key }
        if (entry != null) {
            entry.value = value
            return
        }
        bucket += Entry(key, value)
        if (++count >= pruneAt) {
            prune()
            pruneAt = maxOf(64, count * 2)
        }
    }

    /** Lets go the entries whose keys are gone. */
    private fun prune() {
        count = 0
        val each = buckets.iterator()
        while (each.hasNext()) {
            val bucket = each.next().value
            bucket.removeAll { it.key.get() == null }
            if (bucket.isEmpty()) each.remove() else count += bucket.size
        }
    }
}
