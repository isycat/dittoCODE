package ditto.ide.schema

/** Whether [failure] is the JVM's stack running out (Java's `StackOverflowError`); natively a stack that runs out ends the program, so none is. */
internal expect fun isStackOverflow(failure: Throwable): Boolean
