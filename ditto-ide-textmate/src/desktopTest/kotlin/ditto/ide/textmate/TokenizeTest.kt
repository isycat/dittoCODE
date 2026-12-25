package ditto.ide.textmate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.AbstractLongTimeSource
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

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

    /** A clock that moves on by what [steps] gives each time it is read, as a line's reading does before each match. */
    private class Stepping(private val steps: Iterator<Int>) : AbstractLongTimeSource(DurationUnit.MILLISECONDS) {
        private var now = 0L
        override fun read(): Long {
            if (steps.hasNext()) now += steps.next()
            return now
        }
    }

    private fun words(clock: TimeSource): Grammar.ScopedLine {
        val read = Registry(TextMateTheme.create(emptyList()), { scope -> grammar.takeIf { scope == "source.test" } }).grammar("source.test")!!
        read.tokenizeLineScopes("let var", null)
        read.clock = clock
        return read.tokenizeLineScopes("let var ".repeat(100), null, 500)
    }

    @Test
    fun aPauseOfTheMachineLeavesNoLinePlain() {
        for (at in 0..40) {
            val read = words(Stepping((0..40).map { if (it == at) 60_000 else 0 }.iterator()))
            assertFalse(read.stoppedEarly, "paused at reading $at of the clock")
            assertEquals(200, read.tokens.count { it.second?.scopeNames()?.last() == "keyword.declaration" })
        }
    }

    @Test
    fun aLineThatTakesTooLongIsStopped() {
        assertTrue(words(Stepping(generateSequence(0) { 10 }.iterator())).stoppedEarly, "many short steps")
        val slow = words(Stepping(generateSequence(0) { 60_000 }.iterator()))
        assertTrue(slow.stoppedEarly, "a few endless ones")
        assertTrue(slow.tokens.size < 10, "stopped soon: ${slow.tokens.size}")
    }
}
