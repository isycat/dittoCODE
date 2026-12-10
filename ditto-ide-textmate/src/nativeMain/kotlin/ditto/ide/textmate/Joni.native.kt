package ditto.ide.textmate

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.identityHashCode

/** None is ever made: a native program has no joni. */
actual class JoniExpression private constructor()

actual object Joni {
    actual fun compile(source: String): JoniExpression? = null

    actual fun search(expression: JoniExpression, bytes: ByteArray, start: Int, range: Int): IntArray? = null
}

@OptIn(ExperimentalNativeApi::class)
internal actual fun identityHash(value: Any): Int = value.identityHashCode()
