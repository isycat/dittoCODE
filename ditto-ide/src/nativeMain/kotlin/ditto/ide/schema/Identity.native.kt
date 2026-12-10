package ditto.ide.schema

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.identityHashCode

// An object as a key that equals only itself.
@OptIn(ExperimentalNativeApi::class)
private class Same(val value: Any) {
    override fun equals(other: Any?): Boolean = other is Same && other.value === value
    override fun hashCode(): Int = value.identityHashCode()
}

private class SameMap<K : Any, V : Any> : IdentityMap<K, V> {
    private val map = HashMap<Same, V>()
    override fun get(key: K): V? = map[Same(key)]
    override fun set(key: K, value: V) {
        map[Same(key)] = value
    }
    override fun clear() = map.clear()
}

private class SameSet<T : Any> : IdentitySet<T> {
    private val set = HashSet<Same>()
    override fun add(value: T): Boolean = set.add(Same(value))
    override fun contains(value: T): Boolean = Same(value) in set
    override fun clear() = set.clear()
}

@OptIn(ExperimentalNativeApi::class)
internal actual fun identityHashOf(value: Any): Int = value.identityHashCode()

internal actual fun <K : Any, V : Any> identityMap(): IdentityMap<K, V> = SameMap()

internal actual fun <T : Any> identitySet(): IdentitySet<T> = SameSet()
