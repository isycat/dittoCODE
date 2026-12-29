@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package ditto.ide.textmate

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/** A scanner in Oniguruma's WebAssembly memory, let go there once nothing holds this. */
actual class OnigurumaExpression internal constructor(internal val scanner: Int)

/**
 * vscode-oniguruma's `onig.wasm` (MIT), the module the JVM runs too, run by the browser itself. A page reads a module
 * only in its own time, so a program gives it the module's bytes before its first grammar is read ([start]); until
 * then no expression compiles, and what grammars colour stays plain. One instance serves every scanner.
 */
actual object Oniguruma {
    private var machine: JsAny? = null

    /** The line last searched, kept in Oniguruma's memory at [linePointer] while it is the one searched: each line is searched many times over. */
    private var line: ByteArray? = null
    private var linePointer = 0
    private var lineId = 0

    /** Starts Oniguruma from its [module] (`onig.wasm`'s bytes), once. */
    suspend fun start(module: ByteArray) {
        if (machine != null) return
        val made = withBytes(module) { address -> instantiate(wasmMemory, address, module.size) }
        machine = suspendCoroutine { waiting ->
            made.then(
                onFulfilled = { waiting.resume(it); null },
                onRejected = { waiting.resumeWithException(IllegalStateException("Oniguruma did not start: $it")); null },
            )
        }
    }

    actual fun warm() = Unit

    actual fun compile(source: String): OnigurumaExpression? {
        val machine = machine ?: return null
        val bytes = source.encodeToByteArray()
        val scanner = withBytes(bytes) { address -> createScanner(machine, wasmMemory, address, bytes.size) }
        if (scanner == 0) return null
        return OnigurumaExpression(scanner).also { releaseWith(machine, it.toJsReference(), scanner) }
    }

    actual fun search(expression: OnigurumaExpression, bytes: ByteArray, start: Int): IntArray? {
        val machine = machine ?: return null
        if (line !== bytes) {
            linePointer = withBytes(bytes) { address -> keepLine(machine, linePointer, wasmMemory, address, bytes.size) }
            line = bytes
            lineId++
        }
        val result = find(machine, expression.scanner, lineId, linePointer, bytes.size, start)
        if (result == 0) return null
        val count = intAt(machine, result + 4)
        return IntArray(count * 2) { intAt(machine, result + 8 + it * 4) }
    }

    /** [work] given the address of [bytes] in this module's own memory, which the page copies them from in one step. */
    private inline fun <T> withBytes(bytes: ByteArray, work: (address: Int) -> T): T = withScopedMemoryAllocator { allocator ->
        val pointer = allocator.allocate(bytes.size.coerceAtLeast(1))
        for (i in bytes.indices) (pointer + i).storeByte(bytes[i])
        work(pointer.address.toInt())
    }
}

// What Oniguruma's module asks of its host, as vscode-oniguruma gives it: a copy, the time, more memory, and nothing written.
private fun instantiate(from: JsAny, address: Int, size: Int): Promise<JsAny> = js(
    """(() => {
        const machine = {};
        const imports = {
            env: {
                emscripten_memcpy_big: (to, at, count) => { new Uint8Array(machine.e.memory.buffer).copyWithin(to, at, at + count); },
                emscripten_get_now: () => performance.now(),
                emscripten_resize_heap: (wanted) => {
                    const memory = machine.e.memory;
                    const pages = Math.ceil(((wanted >>> 0) - memory.buffer.byteLength) / 65536);
                    if (pages <= 0) return 1;
                    try { memory.grow(pages); return 1; } catch (e) { return 0; }
                },
            },
            wasi_snapshot_preview1: {
                fd_write: (file, vectors, count, written) => {
                    const view = new DataView(machine.e.memory.buffer);
                    let all = 0;
                    for (let k = 0; k < count; k++) all += view.getUint32(vectors + k * 8 + 4, true);
                    view.setUint32(written, all, true);
                    return 0;
                },
            },
        };
        return WebAssembly.instantiate(new Uint8Array(from.buffer, address, size).slice(), imports).then((made) => {
            machine.e = made.instance.exports;
            machine.e.__wasm_call_ctors();
            machine.gone = new FinalizationRegistry((scanner) => machine.e.freeOnigScanner(scanner));
            return machine;
        });
    })()""",
)

private fun createScanner(machine: JsAny, from: JsAny, address: Int, size: Int): Int = js(
    """(() => {
        const e = machine.e;
        const text = e.omalloc(Math.max(size, 1));
        const pointers = e.omalloc(4);
        const lengths = e.omalloc(4);
        new Uint8Array(e.memory.buffer).set(new Uint8Array(from.buffer, address, size), text);
        const view = new DataView(e.memory.buffer);
        view.setUint32(pointers, text, true);
        view.setUint32(lengths, size, true);
        const scanner = e.createOnigScanner(pointers, lengths, 1);
        e.ofree(text);
        e.ofree(pointers);
        e.ofree(lengths);
        return scanner;
    })()""",
)

/** Lets the scanner go in Oniguruma's memory once [holder] is collected. */
private fun releaseWith(machine: JsAny, holder: JsAny, scanner: Int): Unit = js("{ machine.gone.register(holder, scanner); }")

/** Puts a line in Oniguruma's memory in place of the [last] one; where it is. */
private fun keepLine(machine: JsAny, last: Int, from: JsAny, address: Int, size: Int): Int = js(
    """(() => {
        const e = machine.e;
        if (last !== 0) e.ofree(last);
        const text = e.omalloc(Math.max(size, 1));
        new Uint8Array(e.memory.buffer).set(new Uint8Array(from.buffer, address, size), text);
        return text;
    })()""",
)

private fun find(machine: JsAny, scanner: Int, lineId: Int, text: Int, size: Int, start: Int): Int =
    js("machine.e.findNextOnigScannerMatch(scanner, lineId, text, size, start, 0)")

private fun intAt(machine: JsAny, address: Int): Int = js("new DataView(machine.e.memory.buffer).getInt32(address, true)")
