@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.schema

// An id for each object, the same each time it is asked for, kept by JavaScript as long as the object lives.
@JsFun("(() => { const ids = new WeakMap(); let next = 1; return (value) => { let id = ids.get(value); if (id === undefined) ids.set(value, id = next++); return id; }; })()")
private external fun identityOf(value: JsReference<Any>): Int

internal actual fun identityHashOf(value: Any): Int = identityOf(value.toJsReference())
internal actual fun <K : Any, V : Any> identityMap(): IdentityMap<K, V> = SameMap()
internal actual fun <T : Any> identitySet(): IdentitySet<T> = SameSet()
