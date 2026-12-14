package ditto.ide.markdown


import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MarkdownLinksTest {
    private val line = "See [the **kernels**](https://example.com/a-b \"title\") and ![pile](img/pile.png), <https://x.org> or https://y.org/z."

    @Test
    fun aLinkIsFoundFromItsTextAndItsAddress() {
        assertEquals("https://example.com/a-b", MarkdownLinks.destinationAt(line, line.indexOf("kernels")))
        assertEquals("https://example.com/a-b", MarkdownLinks.destinationAt(line, line.indexOf("a-b")))
        assertEquals("img/pile.png", MarkdownLinks.destinationAt(line, line.indexOf("pile.png")))
    }

    @Test
    fun anAutomaticLinkAndABareAddressAreFound() {
        assertEquals("https://x.org", MarkdownLinks.destinationAt(line, line.indexOf("x.org")))
        assertEquals("https://y.org/z", MarkdownLinks.destinationAt(line, line.indexOf("y.org")))
    }

    @Test
    fun plainTextIsNoLink() {
        assertNull(MarkdownLinks.destinationAt(line, 1))
        assertNull(MarkdownLinks.destinationAt(line, line.indexOf(" and ") + 2))
    }

    @Test
    fun aLinkSpansItsWholeMarkupAndABareAddressLeavesItsFullStop() {
        val inline = line.indexOf("[the")
        assertEquals(inline until line.indexOf(" and"), MarkdownLinks.rangeAt(line, line.indexOf("kernels")))
        val bare = line.indexOf("https://y")
        assertEquals(bare until line.length - 1, MarkdownLinks.rangeAt(line, bare + 3))
        assertNull(MarkdownLinks.rangeAt(line, 1))
    }
}
