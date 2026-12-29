package ditto.ide.schema

/** A map whose keys are the very objects given, not those equal to them (Java's `IdentityHashMap`). */
internal interface IdentityMap<K : Any, V : Any> {
    operator fun get(key: K): V?
    operator fun set(key: K, value: V)
    operator fun contains(key: K): Boolean = get(key) != null
    fun clear()
}

/** A set of the very objects added, not those equal to them. */
internal interface IdentitySet<T : Any> {
    /** Adds [value]; whether it was not there before. */
    fun add(value: T): Boolean
    operator fun contains(value: T): Boolean
    fun clear()
}

/** [value]'s identity hash code: equal for the same object only (Java's `System.identityHashCode`). */
internal expect fun identityHashOf(value: Any): Int

internal expect fun <K : Any, V : Any> identityMap(): IdentityMap<K, V>

internal expect fun <T : Any> identitySet(): IdentitySet<T>

/** An object as a key that equals only itself. */
private class Same(val value: Any) {
    override fun equals(other: Any?): Boolean = other is Same && other.value === value
    override fun hashCode(): Int = identityHashOf(value)
}

/** [identityMap] by each object's identity hash, for a runtime without a map of its own for it. */
internal class SameMap<K : Any, V : Any> : IdentityMap<K, V> {
    private val map = HashMap<Same, V>()
    override fun get(key: K): V? = map[Same(key)]
    override fun set(key: K, value: V) {
        map[Same(key)] = value
    }
    override fun clear() = map.clear()
}

/** [identitySet], likewise. */
internal class SameSet<T : Any> : IdentitySet<T> {
    private val set = HashSet<Same>()
    override fun add(value: T): Boolean = set.add(Same(value))
    override fun contains(value: T): Boolean = Same(value) in set
    override fun clear() = set.clear()
}
