package ditto.ide.yaml

/** How many processors the machine has. */
internal expect fun availableProcessors(): Int

/**
 * Whether [failure] is the program running out of stack, which the JVM reports as an error a reader of deeply nested
 * text can catch; natively it is not reported (nothing to catch), so the answer there is no.
 */
internal expect fun isStackOverflow(failure: Throwable): Boolean

/**
 * How deep collections may nest as YAML is composed before the composer says the stack ran out, as the JVM's does where
 * its stack ends ([isStackOverflow]). On the JVM, no bound: its stack is the bound. Natively a stack that runs out ends
 * the program, so the composer stops itself first, well inside the smallest stack it runs on (a Windows main thread).
 */
internal expect val nestingLimit: Int
