package ditto.ide.schema

internal actual fun isStackOverflow(failure: Throwable): Boolean = failure is StackOverflowError
