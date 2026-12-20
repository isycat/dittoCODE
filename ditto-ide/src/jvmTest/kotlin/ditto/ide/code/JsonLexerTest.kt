package ditto.ide.code

import ditto.ide.code.languages.JsonLanguage
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/** The JSON lexer on the lines a minified file has: one line, many strings. */
class JsonLexerTest {
    private fun lex(line: String): IntArray {
        val lexer = JsonLanguage.lexer()
        val out = LineTokens()
        lexer.line(line, lexer.start, out)
        return out.toArray()
    }

    @Test
    fun aLongLineOfManyStringsReadsInTimeInStepWithItsLength() {
        // 1 MB of a minified file's one line: each string's web addresses were searched for from the line's start.
        val line = "[" + "{\"name\":\"a value\",\"see\":\"https://example.com/a\"},".repeat(20_000) + "{}]"
        val started = System.nanoTime()
        val tokens = lex(line)
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue(seconds < 2, "${line.length} characters read in $seconds s")
        assertTrue(tokens.size > 20_000 * 3 * 4, "every string, brace and comma is a span: ${tokens.size / 3}")
    }

    @Test
    fun aValuesWebAddressIsItsOwnSpanAndANamesIsNot() {
        val line = """{"https://key.example": "see https://example.com/a?b=1 and www.example.org"}"""
        val tokens = lex(line)
        val spans = (tokens.indices step 3).map { line.substring(tokens[it], tokens[it + 1]) }
        assertTrue("https://example.com/a?b=1" in spans, "the value's address: $spans")
        assertTrue("www.example.org" in spans, "and the one by www: $spans")
        assertTrue("\"https://key.example\"" in spans, "a property's name stays whole: $spans")
    }

    @Test
    fun a100kDeepNestedLineReadsInLinearTime() {
        val depth = 100_000
        val line = "[".repeat(depth) + "]".repeat(depth)
        val started = System.nanoTime()
        val tokens = lex(line)
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue(seconds < 1.0, "$depth-deep JSON line lexed in $seconds s")
        assertTrue(tokens.size >= 3 && tokens[0] == 0 && tokens[tokens.size - 2] == depth * 2, "spans cover the full line: ${tokens.size / 3}")
    }
}
