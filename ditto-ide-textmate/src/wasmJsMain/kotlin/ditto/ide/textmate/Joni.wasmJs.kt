package ditto.ide.textmate

actual class JoniExpression private constructor()

actual object Joni {
    actual fun compile(source: String): JoniExpression? = null
    actual fun search(expression: JoniExpression, bytes: ByteArray, start: Int, range: Int): IntArray? = null
}

private var nextIdentity = 1
private val identities = ArrayList<Pair<Any, Int>>()

internal actual fun identityHash(value: Any): Int {
    for ((obj, id) in identities) if (obj === value) return id
    val id = nextIdentity++
    if (identities.size < 4096) identities += value to id
    return id
}
