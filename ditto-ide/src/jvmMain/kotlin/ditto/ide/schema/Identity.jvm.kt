package ditto.ide.schema

import java.util.IdentityHashMap

private class JavaIdentityMap<K : Any, V : Any> : IdentityMap<K, V> {
    private val map = IdentityHashMap<K, V>()
    override fun get(key: K): V? = map[key]
    override fun set(key: K, value: V) {
        map[key] = value
    }
    override fun clear() = map.clear()
}

private class JavaIdentitySet<T : Any> : IdentitySet<T> {
    private val map = IdentityHashMap<T, Boolean>()
    override fun add(value: T): Boolean = map.put(value, true) == null
    override fun contains(value: T): Boolean = map.containsKey(value)
    override fun clear() = map.clear()
}

internal actual fun identityHashOf(value: Any): Int = System.identityHashCode(value)

internal actual fun <K : Any, V : Any> identityMap(): IdentityMap<K, V> = JavaIdentityMap()

internal actual fun <T : Any> identitySet(): IdentitySet<T> = JavaIdentitySet()
