package ditto.ide.module

import ditto.ide.WasmBundled

// Read at once, on the page's thread. A byte a character, as a page's thread may ask for no bytes at once.
@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
private fun request(address: String): String? =
    js("{ const r = new XMLHttpRequest(); r.open('GET', address, false); r.overrideMimeType('text/plain; charset=x-user-defined'); r.send(); return r.status === 200 ? r.responseText : null; }")

actual fun bundledForTests(vararg paths: String) {
    for (path in paths) {
        val file = request("/ditto/ide/$path") ?: error("the test page has no $path")
        WasmBundled.put(path, ByteArray(file.length) { file[it].code.toByte() })
    }
}
