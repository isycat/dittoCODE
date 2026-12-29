package ditto.ide.yaml

internal actual fun availableProcessors(): Int = 1
internal actual fun isStackOverflow(failure: Throwable): Boolean = false
internal actual val nestingLimit: Int = 64
