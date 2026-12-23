package ditto.ide.code.languages

import ditto.ide.code.HighlightKey

/** Web addresses in code, underlined as JetBrains IDEs underline them where they are not under the pointer. */
object Links {
    /** JetBrains' look for a web address at rest: an underline in a colour of its own, the text's colour kept. */
    val INACTIVE_HYPERLINK = HighlightKey.of("INACTIVE_HYPERLINK_ATTRIBUTES")

    /** JetBrains' look for the name a Ctrl+click goes from, while Ctrl is held over it. */
    val CTRL_CLICKABLE = HighlightKey.of("CTRL_CLICKABLE")

    /**
     * What a web address is, as IntelliJ IDEA finds them (`URLUtil.URL_PATTERN`), but for what may not stand before
     * `www.`, which [find] asks: a look-behind reads a long line again from its start at each word natively.
     */
    private val URL = Regex("""\b(?:mailto:|(?:news|(?:ht|f)tps?)://|www\.)[-A-Za-z0-9+$&@#/%?=~_|!:,.;]*[-A-Za-z0-9+$&@#/%=~_|]""")

    /** The first web address in [text] from [from] on, or null. */
    fun find(text: CharSequence, from: Int = 0): IntRange? {
        var at = from
        while (true) {
            val range = URL.find(text, at)?.range ?: return null
            val before = if (range.first > 0) text[range.first - 1] else ' '
            val joined = before.isLetter() || before in '0'..'9' || before == '_' || before == '.'
            if (!joined || !text.startsWith("www.", range.first)) return range
            at = range.first + 1
        }
    }
}
