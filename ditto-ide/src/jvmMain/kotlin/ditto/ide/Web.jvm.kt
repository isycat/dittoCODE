package ditto.ide

import java.util.WeakHashMap

internal actual class WeakKeyMap<K : Any, V : Any> actual constructor() {
    private val map = WeakHashMap<K, V>()

    actual operator fun get(key: K): V? = map[key]

    actual operator fun set(key: K, value: V) {
        map[key] = value
    }
}
