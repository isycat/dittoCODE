package ditto.ide.script

import cnames.structs.ditto_script
import ditto.ide.script.quickjs.DITTO_SCRIPT_OK
import ditto.ide.script.quickjs.DITTO_SCRIPT_TIMED_OUT
import ditto.ide.script.quickjs.ditto_script_call
import ditto.ide.script.quickjs.ditto_script_close
import ditto.ide.script.quickjs.ditto_script_open
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.size_tVar

/** QuickJS built for this target (src/nativeInterop/quickjs), linked in through its interop. */
@OptIn(ExperimentalForeignApi::class)
actual class ScriptEngine actual constructor(pack: ByteArray) : AutoCloseable {
    private var engine: CPointer<ditto_script>? = pack.usePinned { ditto_script_open(it.addressOf(0), pack.size.convert(), MEMORY.convert(), STACK.convert()) }
        ?: error("no memory for a script engine")

    actual fun call(module: String, function: String, argument: String, milliseconds: Int): String = memScoped {
        val engine = checkNotNull(engine) { "the script engine is closed" }
        // A zero after it, so an empty text has an address too.
        val text = argument.encodeToByteArray()
        val out = alloc<CPointerVar<ByteVar>>()
        val size = alloc<size_tVar>()
        val state = text.copyOf(text.size + 1).usePinned { ditto_script_call(engine, module.cstr, function.cstr, it.addressOf(0), text.size.convert(), milliseconds, out.ptr, size.ptr) }
        val given = out.value?.readBytes(size.value.convert())?.decodeToString().orEmpty()
        if (state.toUInt() != DITTO_SCRIPT_OK.toUInt()) throw ScriptException(given, timedOut = state.toUInt() == DITTO_SCRIPT_TIMED_OUT.toUInt())
        given
    }

    actual suspend fun answer(module: String, function: String, argument: String, milliseconds: Int): String = call(module, function, argument, milliseconds)

    actual override fun close() {
        engine?.let { ditto_script_close(it) }
        engine = null
    }

    actual companion object {
        actual val available: Boolean get() = true
        actual val waits: Boolean get() = true
    }
}
