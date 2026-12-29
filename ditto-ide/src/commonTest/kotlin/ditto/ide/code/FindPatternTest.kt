package ditto.ide.code

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Find's patterns, by the engine this program finds with and by Kotlin's own, which every program but the JVM's finds with. */
class FindPatternTest {
    private fun each(source: String, ignoreCase: Boolean = false, check: (FindPattern) -> Unit) {
        check(findPattern(source, ignoreCase))
        check(kotlinFindPattern(source, ignoreCase))
    }

    private fun FindMatcher.all(): List<IntRange> = buildList { while (find()) add(start() until end()) }

    @Test
    fun matchesFollowEachOther() = each("a.") { assertEquals(listOf(0..1, 3..4), it.matcher("ab ac a").all()) }

    @Test
    fun anEmptyMatchGoesOnByOne() = each("x*") { assertEquals(listOf(0 until 0, 1..2, 3 until 3, 4 until 4), it.matcher("axxb").all()) }

    @Test
    fun caseIsFoldedWhereAsked() {
        each("ÉTÉ", ignoreCase = true) { assertEquals(listOf(0..2), it.matcher("été").all()) }
        each("ÉTÉ") { assertEquals(emptyList(), it.matcher("été").all()) }
    }

    @Test
    fun linesBeginAndEndInTheText() = each("^b$") { assertEquals(listOf(2..2), it.matcher("a\nb\nbb").all()) }

    /** The text beyond a region is seen, and no match reaches into it. */
    @Test
    fun aRegionIsSearchedAmongItsText() {
        each("\\bcat") {
            assertEquals(emptyList(), it.matcher("bobcat").region(3, 6).all())
            assertEquals(listOf(4..6), it.matcher("bob cat").region(4, 7).all())
        }
        each("cats?") { assertEquals(listOf(8..10), it.matcher("concat, cat").region(4, 11).all()) }
        each("(?=c)a|b") { assertFalse(it.matcher("abc").region(0, 1).find()) }
    }

    @Test
    fun aMatchStartsAtTheRegionOrNot() = each("b+") {
        assertTrue(it.matcher("abb").region(1, 3).lookingAt())
        assertFalse(it.matcher("abb").lookingAt())
    }

    @Test
    fun aReplacementReadsItsGroups() = each("(\\w)(?<rest>\\w*)") {
        val matcher = it.matcher("one two!")
        val out = StringBuilder()
        while (matcher.find()) matcher.appendReplacement(out, "\${rest}\$1ay\\$")
        assertEquals("neoay\$ wotay\$!", matcher.appendTail(out).toString())
        val single = it.matcher("one two!").region(4, 8)
        assertTrue(single.lookingAt())
        assertEquals("wotay\$", single.expandReplacement("\${rest}\$1ay\\$"))
        assertFailsWith<IndexOutOfBoundsException> { it.matcher("one").also { m -> m.find() }.appendReplacement(StringBuilder(), "\$7") }
        assertFailsWith<IndexOutOfBoundsException> { it.matcher("one").also { m -> m.find() }.expandReplacement("\$7") }
    }

    @Test
    fun aPatternThatDoesNotReadSaysSo() {
        assertFailsWith<FindSyntaxException> { findPattern("(a", false) }
        assertFailsWith<FindSyntaxException> { kotlinFindPattern("(a", false) }
    }
}
