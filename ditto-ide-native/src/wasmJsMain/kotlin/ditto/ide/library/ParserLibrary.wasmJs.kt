@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package ditto.ide.library

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.js.Promise
import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/**
 * The crate as a WebAssembly module (ditto-ide-native's `pageLibrary`), run by the browser itself: a page's program gives it
 * the module's bytes once ([start]), before the first file that needs it. A call that fails ends the module's instance,
 * whose memory is then nobody's to trust: the next call has a new one.
 */
actual object ParserLibrary {
    /** The module compiled, with the instance of it that runs. */
    private var library: JsAny? = null

    /** Starts the library from its [module] (`ditto_ide.wasm`'s bytes), once. */
    suspend fun start(module: ByteArray) {
        if (library != null) return
        val compiled = withScopedMemoryAllocator { allocator ->
            compile(wasmMemory, allocator.allocate(module.size).also { it.put(module) }.address.toInt(), module.size)
        }
        library = suspendCoroutine { waiting ->
            compiled.then(
                onFulfilled = { waiting.resume(it); null },
                onRejected = { waiting.resumeWithException(IllegalStateException("The IDE library did not start: $it")); null },
            )
        }
    }

    actual val available: Boolean get() = library != null

    actual fun rustLineFolds(text: ByteArray): IntArray? {
        val lines = ask("ditto_ide_line_folds", 4, text) ?: return null
        return IntArray(lines.size / 4) { line -> (0..3).fold(0) { value, byte -> value or ((lines[line * 4 + byte].toInt() and 0xff) shl (byte * 8)) } }
    }

    actual fun formatToml(text: ByteArray, path: ByteArray?, indent: ByteArray, config: ByteArray?, configDir: ByteArray?): ByteArray? =
        ask("ditto_ide_format_toml", 1, text, path, indent, config, configDir)

    actual fun tomlSchema(path: ByteArray, config: ByteArray, configDir: ByteArray): ByteArray? = ask("ditto_ide_toml_schema", 1, path, config, configDir)

    actual fun drawSvg(data: ByteArray, directory: ByteArray?, width: Float, height: Float, density: Float): ByteArray? = null

    /** What the library's [call] answers to [texts], in bytes ([unit] to each it counts); null where it gives none or failed. */
    private fun ask(call: String, unit: Int, vararg texts: ByteArray?): ByteArray? {
        val library = library ?: return null
        begin(library)
        for (text in texts) {
            if (text == null) take(library, wasmMemory, 0, -1)
            else withScopedMemoryAllocator { allocator -> take(library, wasmMemory, allocator.allocate(text.size.coerceAtLeast(1)).also { it.put(text) }.address.toInt(), text.size) }
        }
        val size = answer(library, call, unit)
        if (size < 0) return null
        return withScopedMemoryAllocator { allocator ->
            val room = allocator.allocate(size.coerceAtLeast(1))
            give(library, wasmMemory, room.address.toInt())
            ByteArray(size) { (room + it).loadByte() }
        }
    }

    private fun Pointer.put(bytes: ByteArray) {
        for (i in bytes.indices) (this + i).storeByte(bytes[i])
    }
}

// What Rust's standard library asks of its host: random bytes (its maps' seeds), the time, no environment, and nothing written.
private fun compile(from: JsAny, address: Int, size: Int): Promise<JsAny> = js(
    """(() => {
        const library = { texts: [], reply: null };
        const view = () => new DataView(library.e.memory.buffer);
        const host = {
            random_get: (at, count) => { crypto.getRandomValues(new Uint8Array(library.e.memory.buffer, at, count)); return 0; },
            environ_sizes_get: (count, size) => { view().setUint32(count, 0, true); view().setUint32(size, 0, true); return 0; },
            environ_get: () => 0,
            clock_time_get: (clock, precision, at) => { view().setBigUint64(at, BigInt(Math.round(performance.now() * 1e6)), true); return 0; },
            fd_write: (file, vectors, count, written) => {
                let all = 0;
                for (let k = 0; k < count; k++) all += view().getUint32(vectors + k * 8 + 4, true);
                view().setUint32(written, all, true);
                return 0;
            },
            proc_exit: (code) => { throw new Error('exit ' + code); },
            sched_yield: () => 0,
            poll_oneoff: () => 52,
        };
        return WebAssembly.compile(new Uint8Array(from.buffer, address, size).slice()).then((module) => {
            library.start = () => {
                library.e = new WebAssembly.Instance(module, { wasi_snapshot_preview1: host }).exports;
                if (library.e._initialize) library.e._initialize();
            };
            library.start();
            return library;
        });
    })()""",
)

private fun begin(library: JsAny): Unit = js("{ library.texts = []; }")

/** The next text of the call to come, at [address] of the page's own memory; none where [size] is below 0. */
private fun take(library: JsAny, from: JsAny, address: Int, size: Int): Unit =
    js("{ library.texts.push(size < 0 ? null : new Uint8Array(from.buffer, address, size).slice()); }")

/** Makes [call] with the texts taken, its reply held for [give]: how many bytes it is, below 0 for none. */
private fun answer(library: JsAny, call: String, unit: Int): Int = js(
    """(() => {
        library.reply = null;
        try {
            const e = library.e;
            const given = [];
            for (const text of library.texts) {
                const at = text ? e.ditto_ide_room(text.length) : 0;
                if (text) new Uint8Array(e.memory.buffer, at, text.length).set(text);
                given.push(at, text ? text.length : 0);
            }
            const count = e.ditto_ide_room(4);
            const at = e[call](...given, count);
            const values = new DataView(e.memory.buffer).getUint32(count, true);
            e.ditto_ide_free_text(count, 4);
            for (let k = 0; k < given.length; k += 2) if (given[k] !== 0) e.ditto_ide_free_text(given[k], given[k + 1]);
            if (at === 0) return -1;
            library.reply = new Uint8Array(e.memory.buffer, at, values * unit).slice();
            if (unit === 4) e.ditto_ide_free_lines(at, values); else e.ditto_ide_free_text(at, values);
            return library.reply.length;
        } catch (failure) {
            console.warn('The IDE library failed', failure);
            library.start();
            return -1;
        } finally {
            library.texts = [];
        }
    })()""",
)

private fun give(library: JsAny, to: JsAny, address: Int): Unit =
    js("{ new Uint8Array(to.buffer, address, library.reply.length).set(library.reply); library.reply = null; }")
