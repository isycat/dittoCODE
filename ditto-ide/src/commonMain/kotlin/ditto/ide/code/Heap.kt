package ditto.ide.code

/**
 * The most memory the program may hold, in bytes: the JVM's heap limit (Java's `Runtime.maxMemory`). Natively the heap
 * has no limit of its own but the system's memory, which the host gives no way to read yet, so no limit is assumed
 * (IDE-NATIVE-START).
 */
internal expect fun maxHeapBytes(): Long
