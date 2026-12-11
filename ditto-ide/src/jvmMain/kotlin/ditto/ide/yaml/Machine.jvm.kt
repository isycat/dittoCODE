package ditto.ide.yaml

internal actual fun availableProcessors(): Int = Runtime.getRuntime().availableProcessors()

internal actual fun isStackOverflow(failure: Error): Boolean = failure is StackOverflowError

internal actual val nestingLimit: Int = Int.MAX_VALUE
