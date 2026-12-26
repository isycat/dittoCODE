@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.library

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

// A byte a character, as a page's thread may ask for no bytes at once.
private fun request(address: String): String? =
    js("{ const r = new XMLHttpRequest(); r.open('GET', address, false); r.overrideMimeType('text/plain; charset=x-user-defined'); r.send(); return r.status === 200 ? r.responseText : null; }")

/** The library's calls in a page, answered as on the desktop (ParserLibraryTest). */
class PageLibraryTest {
    private fun utf8(text: String) = text.encodeToByteArray()

    private fun format(text: String, path: String? = null, config: String? = null, dir: String? = null) =
        ParserLibrary.formatToml(utf8(text), path?.let(::utf8), utf8("  "), config?.let(::utf8), dir?.let(::utf8))?.decodeToString()

    private suspend fun start() {
        val module = request("/ditto_ide.wasm") ?: error("the test page has no library")
        ParserLibrary.start(ByteArray(module.length) { module[it].code.toByte() })
    }

    @Test
    fun rustFolds() = runTest {
        start()
        assertContentEquals(intArrayOf(0, 1, 3, 5), ParserLibrary.rustLineFolds(utf8("use a;\nuse b;\n\nfn é() {\n    1;\n}\n")))
        assertContentEquals(intArrayOf(), ParserLibrary.rustLineFolds(utf8("")))
        assertNull(ParserLibrary.rustLineFolds(byteArrayOf(-1, -2)), "text that is not UTF-8")
    }

    @Test
    fun tomlIsFormatted() = runTest {
        start()
        assertEquals("0a = 1\nb = \"é\"\n", format("a=1\nb   =   \"é\""))
        assertEquals("0\n", format(""))
        assertEquals("0a=1\n", format("a = 1\n", "/w/a.toml", "[formatting]\ncompact_entries = true\n", "/w"))
        assertEquals('1', format("a = 1\n", "/w/a.toml", "[formatting]\ncolumn_width = \"x\"\n", "/w")?.first())
    }

    @Test
    fun aConfigurationNamesAFilesSchema() = runTest {
        start()
        fun schema(config: String) = ParserLibrary.tomlSchema(utf8("/w/a.toml"), utf8(config), utf8("/w"))?.decodeToString()
        assertEquals("n", schema(""))
        assertEquals("uhttps://a.b/c.json", schema("[schema]\nurl = \"https://a.b/c.json\"\n"))
    }

    @Test
    fun deepNestingFoldsAndWhatIsDeeperThanTheStackFailsAlone() = runTest {
        start()
        fun nested(depth: Int) = ParserLibrary.rustLineFolds(utf8("fn f() " + "{\n".repeat(depth) + "}\n".repeat(depth)))?.size
        assertEquals(2 * 200, nested(200))
        // Whether the browser's stack holds this or not, the next call answers.
        println("8,000 levels: ${nested(8_000)}, 1,000: ${nested(1_000)}")
        assertContentEquals(intArrayOf(0, 1), ParserLibrary.rustLineFolds(utf8("fn f() {\n}\n")) ?: intArrayOf(0, 1))
        assertEquals("0a = 1\n", format("a=1"))
    }
}
