@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.schema

private class WasmIdentityMap<K : Any, V : Any> : IdentityMap<K, V> {
    private val entries = ArrayList<Pair<K, V>>()
    override fun get(key: K): V? = entries.firstOrNull { it.first === key }?.second
    override fun set(key: K, value: V) {
        val index = entries.indexOfFirst { it.first === key }
        if (index >= 0) entries[index] = key to value else entries += key to value
    }
    override fun clear() = entries.clear()
}

private class WasmIdentitySet<T : Any> : IdentitySet<T> {
    private val items = ArrayList<T>()
    override fun add(value: T): Boolean {
        if (items.any { it === value }) return false
        items += value
        return true
    }
    override fun contains(value: T): Boolean = items.any { it === value }
    override fun clear() = items.clear()
}

// An id for each object, the same each time it is asked for, kept by JavaScript as long as the object lives.
@JsFun("(() => { const ids = new WeakMap(); let next = 1; return (value) => { let id = ids.get(value); if (id === undefined) ids.set(value, id = next++); return id; }; })()")
private external fun identityOf(value: JsReference<Any>): Int

internal actual fun identityHashOf(value: Any): Int = identityOf(value.toJsReference())
internal actual fun <K : Any, V : Any> identityMap(): IdentityMap<K, V> = WasmIdentityMap()
internal actual fun <T : Any> identitySet(): IdentitySet<T> = WasmIdentitySet()
internal actual fun isStackOverflow(failure: Throwable): Boolean = false
