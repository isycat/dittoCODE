package ditto.ide.textmate

import kotlin.test.Test
import kotlin.test.assertEquals

/** A grammar read and run where the engine runs (the JVM and each native target), expressions joni cannot read among them. */
class TokenizeTest {
    private val grammar = RawData.parse(
        """
        {
          "scopeName": "source.test",
          "patterns": [
            { "match": "(?<=(?>[\"']|^)[\\t ]*+):", "name": "punctuation.separator" },
            { "match": "\\b(let|var)\\b", "name": "keyword.declaration" },
            { "begin": "\"", "end": "\"", "name": "string.quoted.double" }
          ]
        }
        """.trimIndent(),
        "test.tmLanguage.json",
    )

    @Test
    fun scopesOfALine() {
        val registry = Registry(TextMateTheme.create(emptyList()), { scope -> grammar.takeIf { scope == "source.test" } })
        val line = "let \"a \u00e9\" : var"
        val read = registry.grammar("source.test")!!.tokenizeLineScopes(line, null)
        val scopes = read.tokens.map { (start, scope) -> line.substring(start).take(3) to scope?.scopeNames()?.last() }
        assertEquals(
            listOf(
                "let" to "keyword.declaration", " \"a" to "source.test", "\"a " to "string.quoted.double",
                "a \u00e9" to "string.quoted.double", "\" :" to "string.quoted.double", " : " to "source.test",
                ": v" to "punctuation.separator", " va" to "source.test", "var" to "keyword.declaration",
            ),
            scopes,
        )
    }
}
