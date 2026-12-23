package ditto.ide.toml

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** TOML's numbers, against the patterns that say what one is with its underscores, and numbers longer than any stack is deep. */
class TomlNumbersTest {
    private fun kind(token: String): String {
        val syntax = TomlSyntax.read("a = $token\n")
        val value = (syntax.statements.singleOrNull() as? TomlSyntax.Pair)?.value
        return when {
            syntax.errors.isNotEmpty() -> "none"
            value is TomlSyntax.IntegerValue -> "integer"
            value is TomlSyntax.FloatValue -> "float"
            else -> "none"
        }
    }

    @Test
    fun aNumberIsThePatterns() {
        val integer = Regex("""[+-]?(0|[1-9](_?\d)*)|0x[0-9A-Fa-f](_?[0-9A-Fa-f])*|0o[0-7](_?[0-7])*|0b[01](_?[01])*""")
        val float = Regex("""[+-]?(0|[1-9](_?\d)*)(\.\d(_?\d)*([eE][+-]?\d(_?\d)*)?|[eE][+-]?\d(_?\d)*)""")
        // A well formed number may still be out of its range ("9e999"), which is a value all the same.
        val pieces = listOf("0", "1", "7", "9", "_", "_", ".", "e", "E", "+", "-", "x", "0x", "0o", "0b", "a", "F")
        val random = Random(32)
        repeat(30_000) {
            val token = List(random.nextInt(1, 9)) { pieces.random(random) }.joinToString("")
            assertEquals(integer.matches(token) || float.matches(token), TomlSyntax.isValue(token), token)
        }
    }

    @Test
    fun aNumberOfManyThousandsOfDigitsIsRead() {
        val zeros = "0".repeat(100_000)
        assertEquals("integer", kind("0x1_f"))
        assertEquals("float", kind("1_0.2_5e1_0"))
        assertEquals("float", kind("0.$zeros"))
        assertEquals("float", kind("0." + "0_".repeat(50_000) + "1"))
        assertEquals("none", kind("0x" + "1_".repeat(50_000) + "1"))
        assertEquals("none", kind("1$zeros"))
    }
}
