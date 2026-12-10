package ditto.ide.code

internal actual fun maxHeapBytes(): Long = Runtime.getRuntime().maxMemory()
