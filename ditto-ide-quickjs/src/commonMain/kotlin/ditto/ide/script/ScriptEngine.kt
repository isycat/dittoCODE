package ditto.ide.script

/**
 * A JavaScript engine (QuickJS) over [pack], modules one after another, each a line `<name> <bytes>` and its source. A
 * script has the language and no more: no files, no network, [MEMORY] of memory and [STACK] of stack. One call at a
 * time, on any thread.
 */
expect class ScriptEngine(pack: ByteArray) : AutoCloseable {
    /**
     * What the global [function] that [module] sets gives for [argument], its promise waited out. Throws
     * [ScriptException] where the script throws, or runs past [milliseconds].
     */
    fun call(module: String, function: String, argument: String, milliseconds: Int): String

    override fun close()

    companion object {
        /** Whether this system's build has the engine: every one but the browser's. */
        val available: Boolean
    }
}

/** A script failed: its own error's text; [timedOut] where it was stopped for its time. */
class ScriptException(message: String, val timedOut: Boolean) : RuntimeException(message)

internal const val MEMORY = 256L shl 20

/** Within the least stack a thread that calls it has (512 KB, macOS's for a thread but the first). */
internal const val STACK = 256L shl 10
