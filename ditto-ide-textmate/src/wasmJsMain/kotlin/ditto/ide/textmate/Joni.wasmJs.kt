@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.textmate

actual class JoniExpression private constructor()

actual object Joni {
    actual fun compile(source: String): JoniExpression? = null
    actual fun search(expression: JoniExpression, bytes: ByteArray, start: Int, range: Int): IntArray? = null
}

private var nextIdentity = 1

// The browser keeps each object's number itself, for as long as the object lives.
private val identities: JsAny = newWeakMap()

internal actual fun identityHash(value: Any): Int {
    val key = value.toJsReference()
    val kept = identityOf(identities, key)
    if (kept != 0) return kept
    return (nextIdentity++).also { keepIdentity(identities, key, it) }
}

private fun newWeakMap(): JsAny = js("new WeakMap()")

private fun identityOf(identities: JsAny, key: JsAny): Int = js("identities.get(key) ?? 0")

private fun keepIdentity(identities: JsAny, key: JsAny, id: Int): Unit = js("{ identities.set(key, id); }")
