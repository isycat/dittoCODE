package ditto.ide.textmate

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The scanner: the first match among several expressions, and the faster expressions it searches with where it may. */
class ScannerTest {
    private val never = "\\" + OnigScanner.NEVER

    @Test
    fun alternativesThatCanNeverMatchAreTakenOut() {
        assertEquals("(^)(\\s*)", OnigScanner.withoutNeverBranches("(^|$never)(\\s*)"))
        assertEquals("(?:^)a", OnigScanner.withoutNeverBranches("(?:$never|^)a"))
        assertEquals("(?<x>^)", OnigScanner.withoutNeverBranches("(?<x>^|$never)"))
        // Inside a character class, or the only alternative of its group, it stays.
        assertNull(OnigScanner.withoutNeverBranches("[$never|]"))
        assertNull(OnigScanner.withoutNeverBranches("($never)a"))
        assertNull(OnigScanner.withoutNeverBranches("(^|\\G)"))
    }

    @Test
    fun theFirstMatchWinsAndAnEarlierExpressionWinsATie() {
        val scanner = OnigScanner(listOf("b+", "a", "ab"))
        val line = OnigString("xxabbb")
        val first = scanner.findNextMatch(line, 0)!!
        assertEquals(1, first.index, "`a` begins first, `ab` beside it loses the tie")
        assertEquals(2, first.captures[0].start)
        val next = scanner.findNextMatch(line, 3)!!
        assertEquals(0, next.index)
        assertEquals(3 to 6, next.captures[0].start to next.captures[0].end)
        assertNull(scanner.findNextMatch(OnigString("zzz"), 0))
    }

    @Test
    fun offsetsAreTheLinesOwnBeyondAsciiAndUnmatchableAnchorsStaySo() {
        val scanner = OnigScanner(listOf("é+", "(^|$never)z"))
        val line = OnigString("aéé z")
        val found = scanner.findNextMatch(line, 0)!!
        assertEquals(1 to 3, found.captures[0].start to found.captures[0].end)
        // On a line holding the unmatchable character itself, the expression as VS Code made it is searched.
        val odd = OnigString("${OnigScanner.NEVER}z")
        assertEquals(0, scanner.findNextMatch(odd, 0)!!.captures[0].start)
    }

    @Test
    fun aSurrogateWithoutItsPairTakesThreeBytesAsInVsCode() {
        val line = OnigString("a\uD800b😀c")
        assertEquals(1 + 3 + 1 + 4 + 1, line.bytes.size)
        assertEquals(listOf(0xEF, 0xBF, 0xBD), (1..3).map { line.bytes[it].toInt() and 0xFF }, "U+FFFD stands for it")
        for (char in listOf(0, 1, 2, 3, 5, 6)) assertEquals(char, line.charOffset(line.byteOffset(char)))
        // What follows it is found where it stands.
        val found = OnigScanner(listOf("b", "c")).findNextMatch(line, 0)!!
        assertEquals(2 to 3, found.captures[0].start to found.captures[0].end)
        assertEquals(5, OnigScanner(listOf("c")).findNextMatch(line, 0)!!.captures[0].start)
    }
}
