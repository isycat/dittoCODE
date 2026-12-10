package ditto.ide.yaml

import ditto.ide.code.codePointAt

/** How many UTF-16 units code point [codePoint] takes (Java's Character.charCount). */
internal fun charCount(codePoint: Int): Int = if (codePoint >= 0x10000) 2 else 1

/** The code point that ends just before [index] of [text] (Java's Character.codePointBefore). */
internal fun codePointBefore(text: CharSequence, index: Int): Int {
    val low = text[index - 1]
    if (low.isLowSurrogate() && index >= 2) {
        val high = text[index - 2]
        if (high.isHighSurrogate()) return ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000
    }
    return low.code
}

/** [index] moved by [offset] code points (Java's Character.offsetByCodePoints). */
internal fun offsetByCodePoints(text: CharSequence, index: Int, offset: Int): Int {
    var i = index
    if (offset >= 0) {
        repeat(offset) { i += charCount(codePointAt(text, i)) }
    } else {
        repeat(-offset) { i -= charCount(codePointBefore(text, i)) }
    }
    return i
}
