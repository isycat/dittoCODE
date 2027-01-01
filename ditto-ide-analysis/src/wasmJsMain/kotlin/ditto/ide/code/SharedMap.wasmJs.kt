package ditto.ide.code

actual class SharedMap<K : Any, V : Any> actual constructor() {
    private val map = HashMap<K, V>()
    actual operator fun get(key: K): V? = map[key]
    actual operator fun set(key: K, value: V) {
        map[key] = value
    }
    actual fun getOrPut(key: K, make: (K) -> V): V = map.getOrPut(key) { make(key) }
    actual fun remove(key: K): V? = map.remove(key)
    actual fun clear() = map.clear()
}
