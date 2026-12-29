package ditto.ide.script

import toolkit.libraries.NativeLibraries

/** QuickJS in the native IDE library (ditto-ide-native). */
actual class ScriptEngine actual constructor(pack: ByteArray) : AutoCloseable {
    private var engine = QuickJs.open(pack, MEMORY, STACK).also { check(it != 0L) { "no memory for a script engine" } }

    @Synchronized
    actual fun call(module: String, function: String, argument: String, milliseconds: Int): String {
        check(engine != 0L) { "the script engine is closed" }
        val state = IntArray(1)
        val text = QuickJs.call(engine, module.encodeToByteArray(), function.encodeToByteArray(), argument.encodeToByteArray(), milliseconds, state)?.decodeToString().orEmpty()
        if (state[0] != 0) throw ScriptException(text, timedOut = state[0] == 2)
        return text
    }

    actual suspend fun answer(module: String, function: String, argument: String, milliseconds: Int): String = call(module, function, argument, milliseconds)

    @Synchronized
    actual override fun close() {
        if (engine != 0L) QuickJs.close(engine)
        engine = 0
    }

    actual companion object {
        actual val available: Boolean get() = true
        actual val waits: Boolean get() = true
    }
}

/** The library's calls (ditto-ide-native's script.rs), over ditto_script.h's. */
internal object QuickJs {
    init {
        val library = NativeLibraries.file(QuickJs::class.java, "ditto/ide/native", "ditto-ide")
            ?: throw IllegalStateException("this build carries no native IDE library for ${NativeLibraries.platform()}")
        System.load(library.toAbsolutePath().toString())
    }

    /** An engine over [pack]; 0 where there is no memory for it. */
    @JvmStatic
    external fun open(pack: ByteArray, memory: Long, stack: Long): Long

    /** The text the call gave, UTF-8, how it ended (ditto_script.h's) in [state]; [module] and [function] in UTF-8 too. */
    @JvmStatic
    external fun call(engine: Long, module: ByteArray, function: ByteArray, argument: ByteArray, milliseconds: Int, state: IntArray): ByteArray?

    @JvmStatic
    external fun close(engine: Long)
}
