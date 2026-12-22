package ditto.ide.library

import kotlin.test.assertTrue
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The library's calls on every runtime that has it: through JNI on the JVM, through C natively. */
class ParserLibraryTest {
    private fun utf8(text: String) = text.encodeToByteArray()

    private fun format(text: String, path: String? = null, config: String? = null, dir: String? = null) =
        ParserLibrary.formatToml(utf8(text), path?.let(::utf8), utf8("  "), config?.let(::utf8), dir?.let(::utf8))?.decodeToString()

    @Test
    fun rustFoldsAsRustAnalyzerFoldsIt() {
        assertContentEquals(intArrayOf(0, 1, 3, 5), ParserLibrary.rustLineFolds(utf8("use a;\nuse b;\n\nfn é() {\n    1;\n}\n")))
        assertContentEquals(intArrayOf(), ParserLibrary.rustLineFolds(utf8("")))
        assertNull(ParserLibrary.rustLineFolds(byteArrayOf(-1, -2)), "text that is not UTF-8")
    }

    @Test
    fun deeplyNestedRustFolds() {
        // More than a thread's own stack takes on some systems (512 KB on macOS): it is parsed on one of its own.
        val depth = 1_000
        assertEquals(2 * depth, ParserLibrary.rustLineFolds(utf8("fn f() " + "{\n".repeat(depth) + "}\n".repeat(depth)))?.size)
    }

    @Test
    fun tomlFormatsAsTaploFormatsIt() {
        assertEquals("0a = 1\nb = \"é\"\n", format("a=1\nb   =   \"é\""))
        assertEquals("0\n", format(""))
        assertEquals("0a=1\n", format("a = 1\n", "/w/a.toml", "[formatting]\ncompact_entries = true\n", "/w"))
        assertEquals('1', format("a = 1\n", "/w/a.toml", "[formatting]\ncolumn_width = \"x\"\n", "/w")?.first())
        assertNull(ParserLibrary.formatToml(byteArrayOf(-1), null, utf8("  "), null, null))
    }

    @Test
    fun aTaploConfigurationNamesAFilesSchema() {
        fun schema(config: String) = ParserLibrary.tomlSchema(utf8("/w/a.toml"), utf8(config), utf8("/w"))?.decodeToString()
        assertEquals("n", schema(""))
        assertEquals("o", schema("[schema]\nenabled = false\n"))
        assertEquals("uhttps://a.b/c.json", schema("[schema]\nurl = \"https://a.b/c.json\"\n"))
        assertEquals("ps.json", schema("[schema]\npath = \"s.json\"\n"))
        assertEquals('e', schema("[schema\n")?.first())
    }

    @Test
    fun anSvgIsDrawnAndItsTextInTheSystemsFonts() {
        if (!ParserLibrary.available) return
        val svg = "<svg xmlns='http://www.w3.org/2000/svg' width='40' height='20'><text x='2' y='16' font-size='16'>Ab</text></svg>"
        val answer = ParserLibrary.drawSvg(svg.encodeToByteArray(), null, 0f, 0f, 1f)!!
        assertEquals('0'.code.toByte(), answer[0])
        assertEquals(17 + 40 * 20 * 4, answer.size)
        assertTrue((17 until answer.size).any { answer[it] != 0.toByte() }, "the text is drawn")
        assertEquals('1'.code.toByte(), ParserLibrary.drawSvg("<svg".encodeToByteArray(), null, 0f, 0f, 1f)!![0])
    }
}

