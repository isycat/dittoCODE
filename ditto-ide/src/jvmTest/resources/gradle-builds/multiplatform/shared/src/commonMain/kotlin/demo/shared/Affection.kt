package demo.shared

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

expect fun platformName(): String

class Affection(start: Int) {
    private val level = MutableStateFlow(start)
    val current: StateFlow<Int> get() = level
    fun raise(by: Int) { level.value += by }
    internal fun secret() = "${platformName()} ${level.value}"
}
