package ditto.ide.code

/** A map many threads read and fill, each key's value made once ([getOrPut]). */
expect class SharedMap<K : Any, V : Any>() {
    operator fun get(key: K): V?

    operator fun set(key: K, value: V)

    /** [key]'s value, made by [make] and kept where it has none; made once however many threads ask at once. */
    fun getOrPut(key: K, make: (K) -> V): V

    fun remove(key: K): V?

    fun clear()
}
