@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package ditto.ide.script

import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/**
 * The browser's own engine, in a worker of its own: the pack's modules are given to it as it asks for them, and what a
 * worker has beyond the language (the network, other scripts) is taken from it before any of them runs. A script that
 * runs past its time ends with its worker, and the next call starts another.
 */
actual class ScriptEngine actual constructor(private val pack: ByteArray) : AutoCloseable {
    private var worker: JsAny? = null

    actual fun call(module: String, function: String, argument: String, milliseconds: Int): String =
        throw ScriptException("a page cannot wait for its script: ask with answer", timedOut = false)

    actual suspend fun answer(module: String, function: String, argument: String, milliseconds: Int): String {
        val worker = worker ?: withScopedMemoryAllocator { allocator ->
            val pointer = allocator.allocate(pack.size.coerceAtLeast(1))
            for (i in pack.indices) (pointer + i).storeByte(pack[i])
            start(WORKER, wasmMemory, pointer.address.toInt(), pack.size)
        }.also { worker = it }
        val answer = suspendCoroutine<JsAny> { waiting ->
            ask(worker, module, function, argument, milliseconds).then { waiting.resume(it); null }
        }
        val failure = failed(answer)
        if (failure != null) {
            val late = timedOut(answer)
            if (late) this.worker = null
            throw ScriptException(failure, late)
        }
        return text(answer)
    }

    actual override fun close() {
        worker?.let(::stop)
        worker = null
    }

    actual companion object {
        actual val available: Boolean get() = hasWorkers()
        actual val waits: Boolean get() = false
    }
}

// The worker: the pack read into its modules; a module becomes a script of the page's as it is first asked for, the
// modules it names (by their names in the pack) made so before it, those it asks for later made so then.
private const val WORKER = """
for (const name of ['fetch', 'XMLHttpRequest', 'WebSocket', 'EventSource', 'importScripts', 'indexedDB', 'caches', 'BroadcastChannel']) {
    try { Object.defineProperty(self, name, { value: undefined }); } catch (e) { }
}
let modules = null;
const addresses = new Map();
const loaded = new Map();
function read(pack) {
    const out = new Map();
    const text = new TextDecoder();
    let at = 0;
    while (at < pack.length) {
        const end = pack.indexOf(10, at);
        const head = text.decode(pack.subarray(at, end));
        const space = head.lastIndexOf(' ');
        const size = Number(head.slice(space + 1));
        out.set(head.slice(0, space), text.decode(pack.subarray(end + 1, end + 1 + size)));
        at = end + 1 + size;
    }
    return out;
}
function address(name) {
    const known = addresses.get(name);
    if (known) return known;
    const source = modules.get(name);
    if (source === undefined) throw new ReferenceError("no module '" + name + "'");
    const linked = source
        .replace(/import\("([^"]+)"\)/g, (all, other) => modules.has(other) ? 'dittoModule("' + other + '")' : all)
        .replace(/(from|import)(\s*)"([^"]+)"/g, (all, word, gap, other) => modules.has(other) ? word + gap + '"' + address(other) + '"' : all);
    const made = URL.createObjectURL(new Blob([linked], { type: 'text/javascript' }));
    addresses.set(name, made);
    return made;
}
self.dittoModule = (name) => import(address(name));
self.onmessage = async ({ data }) => {
    if (data.pack) { modules = read(new Uint8Array(data.pack)); return; }
    try {
        if (!loaded.has(data.module)) loaded.set(data.module, self.dittoModule(data.module));
        await loaded.get(data.module);
        self.postMessage({ id: data.id, answer: String(await self[data.name](data.argument)) });
    } catch (e) {
        self.postMessage({ id: data.id, failed: String(e && e.message !== undefined ? e.message : e) });
    }
};
"""

private fun hasWorkers(): Boolean = js("typeof Worker === 'function' && typeof Blob === 'function'")

private fun start(source: String, from: JsAny, address: Int, size: Int): JsAny = js(
    """(() => {
        const made = URL.createObjectURL(new Blob([source], { type: 'text/javascript' }));
        const worker = new Worker(made);
        URL.revokeObjectURL(made);
        const pack = new Uint8Array(from.buffer, address, size).slice().buffer;
        worker.postMessage({ pack }, [pack]);
        return { worker, next: 1 };
    })()""",
)

// Always fulfilled: { answer } or { failed, late }.
private fun ask(engine: JsAny, module: String, name: String, argument: String, milliseconds: Int): Promise<JsAny> = js(
    """new Promise((done) => {
        const id = engine.next++;
        const worker = engine.worker;
        let timer = 0;
        const heard = ({ data }) => {
            if (data.id !== id) return;
            end();
            done(data);
        };
        const broke = (event) => { end(); done({ failed: String(event.message || 'the script engine failed') }); };
        const end = () => { clearTimeout(timer); worker.removeEventListener('message', heard); worker.removeEventListener('error', broke); };
        worker.addEventListener('message', heard);
        worker.addEventListener('error', broke);
        timer = setTimeout(() => { end(); worker.terminate(); done({ failed: 'the script ran past its time', late: true }); }, milliseconds);
        worker.postMessage({ id, module, name, argument });
    })""",
)

private fun failed(answer: JsAny): String? = js("answer.failed === undefined ? null : answer.failed")
private fun timedOut(answer: JsAny): Boolean = js("answer.late === true")
private fun text(answer: JsAny): String = js("answer.answer")
private fun stop(engine: JsAny): Unit = js("engine.worker.terminate()")
