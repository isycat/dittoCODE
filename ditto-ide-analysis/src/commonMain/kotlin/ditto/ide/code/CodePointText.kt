package ditto.ide.code

/** The code point at [index] of [text]: a surrogate pair's whole, else the character (Java's String.codePointAt). */
fun codePointAt(text: CharSequence, index: Int): Int {
    val high = text[index]
    if (high.isHighSurrogate() && index + 1 < text.length) {
        val low = text[index + 1]
        if (low.isLowSurrogate()) return ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000
    }
    return high.code
}

/** Appends code point [cp]: a surrogate pair past U+FFFF (Java's StringBuilder.appendCodePoint). */
fun StringBuilder.appendCodePointOf(cp: Int): StringBuilder {
    if (cp < 0x10000) return append(cp.toChar())
    val offset = cp - 0x10000
    return append((0xD800 + (offset shr 10)).toChar()).append((0xDC00 + (offset and 0x3FF)).toChar())
}

/** The text of code point [cp] (Java's `String(Character.toChars(cp))`). */
fun codePointText(cp: Int): String = StringBuilder(2).appendCodePointOf(cp).toString()

/** [value] in upper-case hexadecimal, at least [digits] digits long (Java's `%0nX`). */
fun hex(value: Int, digits: Int): String = value.toUInt().toString(16).uppercase().padStart(digits, '0')
