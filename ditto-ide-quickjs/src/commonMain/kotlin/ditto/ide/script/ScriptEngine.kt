package ditto.ide.script

/**
 * A JavaScript engine over [pack], modules one after another, each a line `<name> <bytes>` and its source: QuickJS on a
 * desktop, the browser's own engine in a worker of its own in a page. A script has the language and no more: no files,
 * no network; in QuickJS [MEMORY] of memory and [STACK] of stack. One call at a time, on any thread.
 */
expect class ScriptEngine(pack: ByteArray) : AutoCloseable {
    /**
     * What the global [function] that [module] sets gives for [argument], its promise waited out. Throws
     * [ScriptException] where the script throws, or runs past [milliseconds].
     */
    fun call(module: String, function: String, argument: String, milliseconds: Int): String

    /**
     * As [call], without holding the thread while the script runs: the only way where the engine [waits] not, a
     * page's, whose one thread cannot wait for its worker.
     */
    suspend fun answer(module: String, function: String, argument: String, milliseconds: Int): String

    override fun close()

    companion object {
        /** Whether this system's build has the engine. */
        val available: Boolean

        /** Whether [call] can be asked, the thread held until the script is done: everywhere but in a page. */
        val waits: Boolean
    }
}

/** A script failed: its own error's text; [timedOut] where it was stopped for its time. */
class ScriptException(message: String, val timedOut: Boolean) : RuntimeException(message)

internal const val MEMORY = 256L shl 20

/** Within the least stack a thread that calls it has (512 KB, macOS's for a thread but the first). */
internal const val STACK = 256L shl 10
