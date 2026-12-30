package ditto.ide.code

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Find and replace's searching: as written or as a regular expression, case, whole words, and what replaces each match. */
class CodeFindTest {
    private fun found(text: String, query: FindQuery) = CodeFind.search(text, query).let { f -> List(f.size) { text.substring(f.starts[it], f.ends[it]) to f.starts[it] } }

    @Test
    fun textAsWrittenIgnoresCaseUnlessAsked() {
        val text = "Val val VAL value"
        assertEquals(listOf("Val" to 0, "val" to 4, "VAL" to 8, "val" to 12), found(text, FindQuery("val")))
        assertEquals(listOf("val" to 4, "val" to 12), found(text, FindQuery("val", matchCase = true)))
        // Characters that mean something in a regular expression mean nothing as written.
        assertEquals(listOf("a.b" to 4), found("axb a.b", FindQuery("a.b")))
    }

    @Test
    fun wordsOnlyMatchWholeNames() {
        val text = "count counter recount count_2 (count)"
        assertEquals(listOf("count" to 0, "count" to 31), found(text, FindQuery("count", words = true)))
        // A query that is not a name at its ends stands as it is there.
        assertEquals(listOf("(count" to 30), found(text, FindQuery("(count", words = true)))
        assertEquals(emptyList(), found(text, FindQuery("(c", words = true)), "its end runs on into a name")
    }

    @Test
    fun regularExpressionsReadEachLineAndSayWhenTheyDoNotRead() {
        val text = "fun a()\nval b = 1\nfun c()\n"
        assertEquals(listOf("fun" to 0, "fun" to 18), found(text, FindQuery("^fun", regex = true)))
        assertEquals(listOf("" to 7, "" to 17, "" to 25, "" to 26), found(text, FindQuery("$", regex = true)))
        val broken = CodeFind.search(text, FindQuery("(fun", regex = true))
        assertEquals(0, broken.size)
        assertNotNull(broken.error)
    }

    @Test
    fun aPartIsSearchedWithTheTextAroundItSeen() {
        val text = "abc abc abc"
        val f = CodeFind.search(text, FindQuery("\\babc", regex = true), from = 5, to = 11)
        assertEquals(listOf(8), f.starts.toList(), "the part's start is inside a word, so no word starts there")
    }

    @Test
    fun replacementsPutInGroupsAndEscapes() {
        val text = "setX(1); setY(2)"
        val query = FindQuery("set(\\w)\\((\\d)\\)", regex = true)
        val f = CodeFind.search(text, query)
        assertEquals(2, f.size)
        assertEquals("$1 = 1", CodeFind.replacement(text, FindQuery("setX(1)"), f.starts[0], f.ends[0], "$1 = 1"), "as written, as it is")
        assertEquals("x1 = 1", CodeFind.replacement(text, query, f.starts[0], f.ends[0], "x$2 = $2"))
        assertEquals("Y\n2", CodeFind.replacement(text, query, f.starts[1], f.ends[1], "$1\\n$2"))
        // Invalid group references, lone '$', or trailing '\' never throw during regex replace.
        assertEquals("$9", CodeFind.replacement(text, query, f.starts[0], f.ends[0], "$9"))
        assertEquals("$", CodeFind.replacement(text, query, f.starts[0], f.ends[0], "$"))
        assertEquals("\${missing}", CodeFind.replacement(text, query, f.starts[0], f.ends[0], "\${missing}"))
        assertEquals("\\", CodeFind.replacement(text, query, f.starts[0], f.ends[0], "\\"))
        // Reusable matchReplacer handles many matches far into a large text without prefix copying.
        val big = "padding ".repeat(5_000) + "setA(7) setB(8)"
        val bigFound = CodeFind.search(big, query)
        val replacer = CodeFind.matchReplacer(big, query)
        assertEquals(2, bigFound.size)
        assertEquals("A:7", replacer(bigFound.starts[0], bigFound.ends[0], "$1:$2"))
        assertEquals("B:8", replacer(bigFound.starts[1], bigFound.ends[1], "$1:$2"))
    }

    @Test
    fun theNextAndPreviousMatchGoRound() {
        val f = CodeFind.search("a.a.a", FindQuery("a"))
        assertEquals(1, f.atOrAfter(1))
        assertEquals(0, f.atOrAfter(5), "past the last, round to the first")
        assertEquals(2, f.before(0), "before the first, round to the last")
        assertEquals(0, f.before(2))
    }

    @Test
    fun aHugeCountStopsAtTheLimit() {
        val text = "x".repeat(CodeFind.LIMIT + 5)
        val f = CodeFind.search(text, FindQuery("x"))
        assertEquals(CodeFind.LIMIT, f.size)
        assertTrue(f.more)
    }
}
