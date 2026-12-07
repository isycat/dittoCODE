package demo.core

import demo.shared.Affection

expect class Lock() {
    fun lock()
    fun unlock()
}

expect open class Named(name: String) {
    val name: String
}

fun <T> Lock.with(block: () -> T): T { lock(); try { return block() } finally { unlock() } }

internal fun coreSecret(affection: Affection) = affection.current.value
