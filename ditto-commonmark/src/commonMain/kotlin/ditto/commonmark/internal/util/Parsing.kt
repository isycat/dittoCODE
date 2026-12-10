// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal.util

object Parsing {
    const val CODE_BLOCK_INDENT: Int = 4

    fun columnsToNextTabStop(column: Int): Int = 4 - (column % 4)

    /** As Java's String.trim: what is at most U+0020 taken off both ends. */
    fun trim(s: String): String {
        var start = 0
        var end = s.length
        while (start < end && s[start] <= ' ') start++
        while (end > start && s[end - 1] <= ' ') end--
        return if (start == 0 && end == s.length) s else s.substring(start, end)
    }
}
