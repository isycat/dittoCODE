package ditto.ide.yaml

/** How many processors the machine has. */
internal expect fun availableProcessors(): Int

/**
 * Whether [failure] is the program running out of stack, which the JVM reports as an error a reader of deeply nested
 * text can catch; natively it is not reported (nothing to catch), so the answer there is no.
 */
internal expect fun isStackOverflow(failure: Error): Boolean
