package ditto.ide.script

/** No engine is linked into the browser's build. */
actual class ScriptEngine actual constructor(pack: ByteArray) : AutoCloseable {
    actual fun call(module: String, function: String, argument: String, milliseconds: Int): String =
        throw ScriptException("no script engine in this build", timedOut = false)

    actual override fun close() = Unit

    actual companion object {
        actual val available: Boolean get() = false
    }
}
