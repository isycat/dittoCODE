package ditto.ide.code

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

actual class SharedMap<K : Any, V : Any> actual constructor() : SynchronizedObject() {
    private val map = HashMap<K, V>()

    actual operator fun get(key: K): V? = synchronized(this) { map[key] }

    actual operator fun set(key: K, value: V) = synchronized(this) { map[key] = value }

    actual fun getOrPut(key: K, make: (K) -> V): V = synchronized(this) { map.getOrPut(key) { make(key) } }

    actual fun remove(key: K): V? = synchronized(this) { map.remove(key) }

    actual fun clear() = synchronized(this) { map.clear() }
}
