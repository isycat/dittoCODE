package ditto.ide.code

/** What the JVM program's heap is given (-Xmx2g): a check that takes too much of that starves the machine as well as the editor. */
internal actual fun maxHeapBytes(): Long = 2L shl 30
