package demo.lib

import demo.core.Lock
import demo.core.Named
import demo.core.with
import org.jetbrains.annotations.Contract

class Person(name: String) : Named(name)

@Contract(pure = true)
fun guarded(lock: Lock = Lock()): Int = lock.with { JavaPart.twice(lock.holdCount + 1) }

internal fun libSecret() = 1

class Floor

internal const val storeys = 2
