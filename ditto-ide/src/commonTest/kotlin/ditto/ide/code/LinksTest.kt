package ditto.ide.code

import ditto.ide.code.languages.Links
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** Web addresses in code are IntelliJ IDEA's pattern's, and found in a long line without reading it again at each word. */
class LinksTest {
    @Test
    fun webAddressesAreThePatterns() {
        val pattern = Regex("""\b(mailto:|(news|(ht|f)tp(s?))://|((?<![\p{L}0-9_.])(www\.)))[-A-Za-z0-9+$&@#/%?=~_|!:,.;]*[-A-Za-z0-9+$&@#/%=~_|]""")
        val pieces = listOf("www.", "www.", "http://", "https://", "ftp://", "news://", "mailto:", "a", "é", "1", "_", ".", " ", "\"", "-", ",")
        val random = Random(32)
        repeat(20_000) {
            val text = List(random.nextInt(0, 9)) { pieces.random(random) }.joinToString("")
            val found = generateSequence(Links.find(text)) { Links.find(text, it.last + 1) }.toList()
            assertEquals(pattern.findAll(text).map { it.range }.toList(), found, text)
        }
    }

    @Test
    fun aLongLineIsReadOnce() {
        val text = "word word. ".repeat(20_000) + "www.example.com"
        val took = measureTime { assertEquals("www.example.com", text.substring(Links.find(text)!!)) }
        assertTrue(took < 5.seconds, "took $took")
    }
}
