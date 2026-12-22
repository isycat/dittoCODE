package ditto.ide.toml

import toolkit.files.filePath
import ditto.ide.code.CodeFormat
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TOML formatted as Taplo formats it: each result is what Taplo's CLI (`taplo fmt`, built at the commit ditto-ide-native
 * pins) made of the same file, in toml-format/.
 */
class TomlFormatTest {
    private fun resource(name: String) = TomlFormatTest::class.java.getResource("/toml-format/$name")!!.readText()

    @Test
    fun formatsAsTaplo() {
        for (name in listOf("messy", "broken")) {
            assertEquals(resource("$name.formatted.toml"), TomlFormat.format(resource("$name.toml"), null, "  ").getOrThrow(), name)
        }
    }

    @Test
    fun takesTheEditorsIndent() {
        // Over 80 columns, so Taplo puts each item on its own line.
        val items = (1..12).map { "\"item-$it\"" }
        val formatted = TomlFormat.format("a = [${items.joinToString(", ")}]\n", null, "\t").getOrThrow()
        assertEquals("a = [\n${items.joinToString("") { "\t$it,\n" }}]\n", formatted)
    }

    @Test
    fun followsTheNearestConfigurationAndItsRules() {
        val dir = Files.createTempDirectory("toml-format")
        try {
            dir.resolve(".taplo.toml").writeText(resource("config.taplo.toml"))
            val sub = dir.resolve("sub").createDirectories().resolve("Cargo.toml")
            val top = dir.resolve("top.toml")
            val messy = resource("messy.toml")
            // A rule for sub/** with keys: only [dependencies] there takes its indent.
            assertEquals(resource("messy.sub.formatted.toml"), TomlFormat.format(messy, sub.filePath, "  ").getOrThrow())
            assertEquals(resource("messy.top.formatted.toml"), TomlFormat.format(messy, top.filePath, "  ").getOrThrow())
            assertEquals(dir.resolve(".taplo.toml").filePath, TomlFormat.config(sub.filePath))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun laysRulesOverEachOtherAsTaplo() {
        val dir = Files.createTempDirectory("toml-format")
        try {
            // Nested keyed rules, a rule for every key after them, the file's exclude and crlf (the editor keeps its own).
            dir.resolve(".taplo.toml").writeText(resource("scopes.taplo.toml"))
            val messy = resource("messy.toml")
            assertEquals(resource("messy.scopes.formatted.toml"), TomlFormat.format(messy, dir.resolve("a.toml").filePath, "  ").getOrThrow())
            val left = TomlFormat.format(messy, dir.resolve("skip").createDirectories().resolve("b.toml").filePath, "  ").exceptionOrNull()!!
            assertEquals(".taplo.toml: its include and exclude leave this file out", TomlFormat.reason(left))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun formatsWithAPathAndNoConfiguration() {
        val dir = Files.createTempDirectory("toml-format")
        try {
            assertEquals(resource("messy.formatted.toml"), TomlFormat.format(resource("messy.toml"), dir.resolve("a.toml").filePath, "  ").getOrThrow())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun saysWhereTheConfigurationIsWrong() {
        val dir = Files.createTempDirectory("toml-format")
        try {
            // Typed as Taplo types them: a number given as a string, a string given as a number.
            for (formatting in listOf("column_width = \"40\"", "indent_string = 4")) {
                dir.resolve("taplo.toml").writeText("[formatting]\n$formatting\n")
                val failure = TomlFormat.format("a=1\n", dir.resolve("a.toml").filePath, "  ").exceptionOrNull()
                assertTrue(failure != null && TomlFormat.reason(failure).startsWith("taplo.toml: [formatting]: "), formatting)
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun leavesAnInlineTableOverLinesAsItIs() {
        // Taplo reads TOML 1.0 and would join these lines.
        val failure = TomlFormat.format(resource("v11.toml"), null, "  ").exceptionOrNull()!!
        assertEquals("Taplo would join the lines of the inline table on line 2 (TOML 1.1), so it is left as it is", TomlFormat.reason(failure))
        // The rest of TOML 1.1 it leaves as it is where it cannot read it, and formats around it.
        assertEquals("a = \"\\e\"\nb = { c = 1 }\n", TomlFormat.format("a = \"\\e\"\nb = {c=1,}\n", null, "  ").getOrThrow())
        // An inline table not closed yet, as while typing, is formatted as Taplo formats it.
        assertTrue(TomlFormat.format("a = { b = 1\n\n[next]\n", null, "  ").isSuccess)
    }

    @Test
    fun knowsInlineTablesOverLines() {
        fun lined(text: String) = TomlSyntax.read(text).linedTables
        assertEquals(listOf(4), lined("a = {\n  b = 1 }\n"))
        assertEquals(listOf(4), lined("a = { b = 1 # c\n}\n"))
        assertEquals(listOf(8), lined("a = [1, {\nb = 1}]\n"))
        assertEquals(listOf(10), lined("a = { b = {\nc = 1}}\n"))
        // TOML 1.0 has these: a value over lines in an inline table; a table never closed is no table over lines.
        assertEquals(emptyList(), lined("a = { b = [1,\n2], c = \"\"\"x\ny\"\"\" }\n"))
        assertEquals(emptyList(), lined("a = { b = 1\n\n[next]\n"))
    }

    @Test
    fun isTomlsFormatter() {
        assertEquals(TomlFormat, CodeFormat.formatterFor(ditto.ide.code.languages.TomlLanguage))
    }
}
