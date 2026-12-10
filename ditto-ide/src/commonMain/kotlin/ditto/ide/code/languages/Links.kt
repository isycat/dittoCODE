package ditto.ide.code.languages

import ditto.ide.code.HighlightKey

/** Web addresses in code, underlined as JetBrains IDEs underline them where they are not under the pointer. */
object Links {
    /** JetBrains' look for a web address at rest: an underline in a colour of its own, the text's colour kept. */
    val INACTIVE_HYPERLINK = HighlightKey.of("INACTIVE_HYPERLINK_ATTRIBUTES")

    /** JetBrains' look for the name a Ctrl+click goes from, while Ctrl is held over it. */
    val CTRL_CLICKABLE = HighlightKey.of("CTRL_CLICKABLE")

    /** What a web address is, as IntelliJ IDEA finds them (`URLUtil.URL_PATTERN`). */
    val URL: Regex = Regex("""\b(mailto:|(news|(ht|f)tp(s?))://|((?<![\p{L}0-9_.])(www\.)))[-A-Za-z0-9+$&@#/%?=~_|!:,.;]*[-A-Za-z0-9+$&@#/%=~_|]""")

    /**
     * The first [length] characters of [text], not copied: a pattern searched in it sees the text before where it starts
     * (its word edges and look-behinds) but nothing past [length].
     */
    internal class Prefix(private val text: CharSequence, override val length: Int) : CharSequence {
        override fun get(index: Int): Char = text[index]

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex, endIndex)

        override fun toString(): String = text.substring(0, length)
    }
}
