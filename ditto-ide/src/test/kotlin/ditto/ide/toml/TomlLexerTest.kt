package ditto.ide.toml

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.languages.TomlLanguage.BOOLEAN
import ditto.ide.code.languages.TomlLanguage.COMMENT
import ditto.ide.code.languages.TomlLanguage.DATE
import ditto.ide.code.languages.TomlLanguage.INVALID_ESCAPE
import ditto.ide.code.languages.TomlLanguage.KEY
import ditto.ide.code.languages.TomlLanguage.NUMBER
import ditto.ide.code.languages.TomlLanguage.STRING
import ditto.ide.code.languages.TomlLanguage.VALID_ESCAPE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** TOML coloured as IntelliJ IDEA's TOML plugin colours it, line by line, and folded as it folds. */
class TomlLexerTest {
    /** Each line's spans, as (text, key). */
    private fun lex(text: String): List<List<Pair<String, HighlightKey>>> {
        val lexer = TomlLanguage.lexer()
        var state = lexer.start
        return text.lines().map { line ->
            val out = LineTokens()
            state = lexer.line(line, state, out)
            val t = out.toArray()
            (t.indices step 3).map { line.substring(t[it], t[it + 1]) to HighlightKey.byId(t[it + 2]) }
        }
    }

    @Test
    fun aTomlFileIsTomlAndHashComments() {
        assertSame(TomlLanguage, Language.forFile("gradle/libs.versions.toml"))
        assertEquals("#", TomlLanguage.lineComment)
    }

    @Test
    fun keysValuesAndHeadersAsIntelliJColoursThem() {
        val lines = lex(
            """
            [server."alpha.beta"] # a table
            ip = "10.0.0.1"
            port.number = 8_000
            on = true
            when = 1979-05-27 07:32:00Z
            at = 07:32
            ratio = -inf
            2024-01-01 = 'a date as a key'
            """.trimIndent(),
        )
        assertEquals(listOf("server" to KEY, "\"alpha.beta\"" to STRING, "# a table" to COMMENT), lines[0])
        assertEquals(listOf("ip" to KEY, "\"10.0.0.1\"" to STRING), lines[1])
        assertEquals(listOf("port" to KEY, "number" to KEY, "8_000" to NUMBER), lines[2])
        assertEquals(listOf("on" to KEY, "true" to BOOLEAN), lines[3])
        assertEquals(listOf("when" to KEY, "1979-05-27 07:32:00Z" to DATE), lines[4])
        assertEquals(listOf("at" to KEY, "07:32" to DATE), lines[5])
        assertEquals(listOf("ratio" to KEY, "-inf" to NUMBER), lines[6])
        assertEquals(listOf("2024-01-01" to KEY, "'a date as a key'" to STRING), lines[7])
    }

    @Test
    fun escapesAndMultiLineStrings() {
        val lines = lex(
            "a = \"x\\ty\\q\\e\\x41\\u00\"\n" +
                "b = \"\"\"first \\\n" +
                "  second\"\"\"\"\" # after\n" +
                "c = '''raw \\n'''",
        )
        assertEquals(
            listOf("a" to KEY, "\"x" to STRING, "\\t" to VALID_ESCAPE, "y" to STRING, "\\q" to INVALID_ESCAPE, "\\e\\x41" to VALID_ESCAPE, "\\u00\"" to INVALID_ESCAPE),
            lines[0],
        )
        assertEquals(listOf("b" to KEY, "\"\"\"first " to STRING, "\\" to VALID_ESCAPE), lines[1])
        assertEquals(listOf("  second\"\"\"\"\"" to STRING, "# after" to COMMENT), lines[2])
        assertEquals(listOf("c" to KEY, "'''raw \\n'''" to STRING), lines[3])
    }

    @Test
    fun inlineTablesAndArraysOverLines() {
        val lines = lex(
            """
            point = {
              x = 1, # TOML 1.1
              y = [2,
                3],
            }
            next = 4
            """.trimIndent(),
        )
        assertEquals(listOf("x" to KEY, "1" to NUMBER, "# TOML 1.1" to COMMENT), lines[1])
        assertEquals(listOf("y" to KEY, "2" to NUMBER), lines[2])
        assertEquals(listOf("3" to NUMBER), lines[3])
        assertEquals(listOf("next" to KEY, "4" to NUMBER), lines[5])
    }

    @Test
    fun anArrayLeftOpenAsItIsTypedLeavesTheNextStatementsColoured() {
        val lines = lex("a = [1,\n[table]\nkey = 2\nb = {\n  c = 1\n[next]\n")
        assertEquals(listOf("table" to KEY), lines[1])
        assertEquals(listOf("key" to KEY, "2" to NUMBER), lines[2])
        assertEquals(listOf("c" to KEY, "1" to NUMBER), lines[4])
        assertEquals(listOf("next" to KEY), lines[5])
    }

    @Test
    fun whatIsNoValueIsABadCharacter() {
        assertEquals(listOf("a" to KEY, "yes" to DefaultKeys.BAD_CHARACTER), lex("a = yes")[0])
    }

    @Test
    fun tablesArraysInlineTablesAndCommentsFoldAsIntelliJFoldsThem() {
        val text = """
            # One
            # Two
            [a]
            x = [
              1,
            ]
            y = { z = 1 }

            # region Versions
            [[b]]
            q = 1
            # endregion
            [c]
        """.trimIndent()
        val regions = TomlFolding.regions(text).map { text.substring(it.start, it.end) to it.placeholder }
        assertEquals(
            listOf(
                "\n# Two" to "#...",
                "\nx = [\n  1,\n]\ny = { z = 1 }" to "{...}",
                "[\n  1,\n]" to "[...]",
                "# region Versions\n[[b]]\nq = 1\n# endregion" to "Versions",
                "\nq = 1" to "{...}",
            ),
            regions,
        )
    }
}
