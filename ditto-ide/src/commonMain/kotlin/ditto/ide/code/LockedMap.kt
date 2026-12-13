package ditto.ide.code

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** A map many threads read and change, each call whole under one lock; its keys, values and entries read as copies. */
internal class LockedMap<K : Any, V : Any> {
    private val lock = SynchronizedObject()
    private val map = HashMap<K, V>()

    operator fun get(key: K): V? = synchronized(lock) { map[key] }

    operator fun set(key: K, value: V) {
        synchronized(lock) { map[key] = value }
    }

    /** Sets [key] to [value]; what it was before. */
    fun put(key: K, value: V): V? = synchronized(lock) { map.put(key, value) }

    fun remove(key: K): V? = synchronized(lock) { map.remove(key) }

    fun containsKey(key: K): Boolean = synchronized(lock) { key in map }

    /** [key]'s value, made by [make] and kept where it has none, made once however many threads ask at once. */
    fun getOrPut(key: K, make: () -> V): V = synchronized(lock) { map.getOrPut(key, make) }

    /** [key]'s value changed by [change] where it has one: the new value, or null where it had none. */
    fun computeIfPresent(key: K, change: (V) -> V): V? = synchronized(lock) { map[key]?.let(change)?.also { map[key] = it } }

    val keys: List<K> get() = synchronized(lock) { map.keys.toList() }

    val values: List<V> get() = synchronized(lock) { map.values.toList() }

    val entries: List<Pair<K, V>> get() = synchronized(lock) { map.entries.map { it.key to it.value } }

    fun clear() {
        synchronized(lock) { map.clear() }
    }
}
