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
