package ditto.ide.markdown

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * What is read by hand of a table's lines because a pattern is too slow or goes too deep for a long line natively: the
 * same as the patterns that say what it is, and quick in a long line.
 */
class MarkdownLongLinesTest {
    private val random = Random(32)

    private fun line(pieces: List<String>, most: Int) = List(random.nextInt(0, most)) { pieces.random(random) }.joinToString("")

    @Test
    fun aDelimiterRowIsThePatterns() {
        val pattern = Regex("""^\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?\s*$""")
        val pieces = listOf("-", "--", ":", "|", "|", " ", "\t", "a")
        repeat(20_000) {
            val row = line(pieces, 9)
            assertEquals('-' in row && pattern.matches(row), MarkdownTables.delimiterRow(row), "\"$row\"")
        }
    }

    @Test
    fun whatStandsBeforeATablesRowIsThePatterns() {
        val quotes = Regex("""^[ \t]*(?:>[ \t]*)*""")
        val markers = Regex("""^[ \t]*(?:(?:>|(?:[-*+]|\d{1,9}[.)])(?=[ \t]))[ \t]*)*""")
        val pieces = listOf(">", ">", " ", " ", "\t", "-", "*", "+", "1", "1234567890", ".", ")", "|")
        repeat(20_000) {
            val text = line(pieces, 9)
            assertEquals(quotes.find(text)!!.value.length, MarkdownTables.outside(text), "\"$text\"")
            assertEquals(markers.find(text)!!.value.length, MarkdownTables.outside(text, header = true), "\"$text\"")
        }
    }

    @Test
    fun theTablesOfATextAreThePatterns() {
        val any = "[^\\n\\r\\u2028\\u2029]"
        val row = "\\|?$any*\\|$any*\\|?"
        val many = "(?:\\|? *:?-+:? *\\|)(?: *:?-+:? *\\|)*(?: *:?-+:? *\\|?)"
        val pattern = Regex("$row\\r?\\n[ \\t]*(?:$many|(?:\\| *:?-+:? *\\|))[ \\t]*(?:\\r?\\n$row)*")
        val pieces = listOf("|", "|", "|-|-|", "|-|", "-|-", "\n", "\n", "\n", "\r\n", "\r", "\u2028", " ", "a", ":")
        repeat(20_000) {
            val text = line(pieces, 14)
            assertEquals(pattern.findAll(text).map { it.range }.toList(), MarkdownTableFormat.tables(text), text)
        }
    }

    @Test
    fun longLinesAreReadInNoTimeAndNoDepth() {
        val took = measureTime {
            assertEquals(60_000, MarkdownTables.outside("> ".repeat(30_000)))
            assertEquals(60_000, MarkdownTables.outside("- ".repeat(30_000), header = true))
            assertTrue(MarkdownTables.delimiterRow("|" + "-|".repeat(30_000)))
            assertEquals(null, MarkdownLinks.destinationAt("[x](".repeat(15_000), 5))
            val words = "word ".repeat(12_000) + "\n"
            assertEquals(words, MarkdownTableFormat.format(words).getOrThrow())
            val table = "| a | b |\n| --- | --- |\n" + "| c | d |\n".repeat(20_000)
            assertEquals(1, MarkdownTableFormat.tables(table).size)
        }
        assertTrue(took < 10.seconds, "took $took")
    }
}
