package ditto.ide.code

/**
 * The most memory the program may hold, in bytes: the JVM's heap limit (Java's `Runtime.maxMemory`). Natively the heap
 * has no limit of its own, so it is what the JVM program is given: without one, YAML's problem check took 8 GB and more
 * on a file of 100 MB (IDE-40).
 */
internal expect fun maxHeapBytes(): Long
