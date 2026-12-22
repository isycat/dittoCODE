package ditto.commonmark

// Read at once, on the page's thread: the test page's own server has the files (karma.config.d/test-files.js).
@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
private fun request(address: String): String? =
    js("{ const r = new XMLHttpRequest(); r.open('GET', address, false); r.overrideMimeType('text/plain; charset=utf-8'); r.send(); return r.status === 200 ? r.responseText : null; }")

actual fun testResource(name: String): String = request("/base/kotlin/$name") ?: error("the test page has no $name")
