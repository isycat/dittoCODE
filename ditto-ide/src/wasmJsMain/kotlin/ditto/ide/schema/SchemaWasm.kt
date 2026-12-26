@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.schema

// By each object's id ([identityHashOf]), which no other object has.
private class WasmIdentityMap<K : Any, V : Any> : IdentityMap<K, V> {
    private val entries = HashMap<Int, V>()
    override fun get(key: K): V? = entries[identityHashOf(key)]
    override fun set(key: K, value: V) {
        entries[identityHashOf(key)] = value
    }
    override fun clear() = entries.clear()
}

private class WasmIdentitySet<T : Any> : IdentitySet<T> {
    private val items = HashSet<Int>()
    override fun add(value: T): Boolean = items.add(identityHashOf(value))
    override fun contains(value: T): Boolean = identityHashOf(value) in items
    override fun clear() = items.clear()
}

// An id for each object, the same each time it is asked for, kept by JavaScript as long as the object lives.
@JsFun("(() => { const ids = new WeakMap(); let next = 1; return (value) => { let id = ids.get(value); if (id === undefined) ids.set(value, id = next++); return id; }; })()")
private external fun identityOf(value: JsReference<Any>): Int

internal actual fun identityHashOf(value: Any): Int = identityOf(value.toJsReference())
internal actual fun <K : Any, V : Any> identityMap(): IdentityMap<K, V> = WasmIdentityMap()
internal actual fun <T : Any> identitySet(): IdentitySet<T> = WasmIdentitySet()
internal actual fun isStackOverflow(failure: Throwable): Boolean = false
