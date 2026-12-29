package ditto.ide.schema

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.identityHashCode

@OptIn(ExperimentalNativeApi::class)
internal actual fun identityHashOf(value: Any): Int = value.identityHashCode()

internal actual fun <K : Any, V : Any> identityMap(): IdentityMap<K, V> = SameMap()

internal actual fun <T : Any> identitySet(): IdentitySet<T> = SameSet()
