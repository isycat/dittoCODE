// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.text

/** Matches a character. */
fun interface CharMatcher {
    fun matches(c: Char): Boolean
}

/** Matches ASCII characters of a set. */
class AsciiMatcher private constructor(private val set: LongArray) : CharMatcher {
    override fun matches(c: Char): Boolean = c.code < 128 && set[c.code shr 6] and (1L shl (c.code and 63)) != 0L

    fun newBuilder(): Builder = Builder(set.copyOf())

    class Builder internal constructor(private val set: LongArray) {
        fun c(c: Char): Builder {
            require(c.code <= 127) { "Can only match ASCII characters" }
            set[c.code shr 6] = set[c.code shr 6] or (1L shl (c.code and 63))
            return this
        }

        fun anyOf(s: String): Builder {
            for (ch in s) c(ch)
            return this
        }

        fun anyOf(characters: Set<Char>): Builder {
            for (ch in characters) c(ch)
            return this
        }

        fun range(from: Char, toInclusive: Char): Builder {
            var ch = from
            while (ch <= toInclusive) {
                c(ch)
                ch++
            }
            return this
        }

        fun build(): AsciiMatcher = AsciiMatcher(set)
    }

    companion object {
        fun builder(): Builder = Builder(LongArray(2))
        fun builder(matcher: AsciiMatcher): Builder = Builder(matcher.set.copyOf())
    }
}

/** Finding and skipping characters, and Unicode classes of code points as CommonMark defines them. */
object Characters {
    fun find(c: Char, s: CharSequence, startIndex: Int): Int {
        for (i in startIndex until s.length) if (s[i] == c) return i
        return -1
    }

    fun findLineBreak(s: CharSequence, startIndex: Int): Int {
        for (i in startIndex until s.length) {
            when (s[i]) {
                '\n', '\r' -> return i
            }
        }
        return -1
    }

    fun isBlank(s: CharSequence): Boolean = skipSpaceTab(s, 0, s.length) == s.length

    fun hasNonSpace(s: CharSequence): Boolean {
        val length = s.length
        return skip(' ', s, 0, length) != length
    }

    fun isLetter(s: CharSequence, index: Int): Boolean = UnicodeClasses.isLetter(codePointAt(s, index))

    fun isSpaceOrTab(s: CharSequence, index: Int): Boolean {
        if (index < s.length) {
            when (s[index]) {
                ' ', '\t' -> return true
            }
        }
        return false
    }

    fun isPunctuationCodePoint(codePoint: Int): Boolean {
        if (UnicodeClasses.isPunctuationOrSymbol(codePoint)) return true
        return when (codePoint) {
            '$'.code, '+'.code, '<'.code, '='.code, '>'.code, '^'.code, '`'.code, '|'.code, '~'.code -> true
            else -> false
        }
    }

    fun isWhitespaceCodePoint(codePoint: Int): Boolean = when (codePoint) {
        ' '.code, '\t'.code, '\n'.code, 0x0C, '\r'.code -> true
        else -> UnicodeClasses.isSpaceSeparator(codePoint)
    }

    fun skip(skip: Char, s: CharSequence, startIndex: Int, endIndex: Int): Int {
        for (i in startIndex until endIndex) if (s[i] != skip) return i
        return endIndex
    }

    fun skipBackwards(skip: Char, s: CharSequence, startIndex: Int, lastIndex: Int): Int {
        var i = startIndex
        while (i >= lastIndex) {
            if (s[i] != skip) return i
            i--
        }
        return lastIndex - 1
    }

    fun skipSpaceTab(s: CharSequence, startIndex: Int, endIndex: Int): Int {
        for (i in startIndex until endIndex) {
            when (s[i]) {
                ' ', '\t' -> {}
                else -> return i
            }
        }
        return endIndex
    }

    fun skipSpaceTabBackwards(s: CharSequence, startIndex: Int, lastIndex: Int): Int {
        var i = startIndex
        while (i >= lastIndex) {
            when (s[i]) {
                ' ', '\t' -> {}
                else -> return i
            }
            i--
        }
        return lastIndex - 1
    }

    /** The code point at [index], as Java's Character.codePointAt: a surrogate pair's, or the lone char's. */
    fun codePointAt(s: CharSequence, index: Int): Int {
        val high = s[index]
        if (high.isHighSurrogate() && index + 1 < s.length) {
            val low = s[index + 1]
            if (low.isLowSurrogate()) return toCodePoint(high, low)
        }
        return high.code
    }

    /** The code point before [index], as Java's Character.codePointBefore. */
    fun codePointBefore(s: CharSequence, index: Int): Int {
        val low = s[index - 1]
        if (low.isLowSurrogate() && index - 2 >= 0) {
            val high = s[index - 2]
            if (high.isHighSurrogate()) return toCodePoint(high, low)
        }
        return low.code
    }

    /** How many chars [codePoint] takes, as Java's Character.charCount. */
    fun charCount(codePoint: Int): Int = if (codePoint >= 0x10000) 2 else 1

    /** [codePoint] written as chars, as Java's Character.toChars; fails on one out of Unicode's range. */
    fun appendCodePoint(sb: StringBuilder, codePoint: Int): StringBuilder {
        require(codePoint in 0..0x10FFFF) { "Not a valid Unicode code point: $codePoint" }
        if (codePoint < 0x10000) {
            sb.append(codePoint.toChar())
        } else {
            val offset = codePoint - 0x10000
            sb.append((0xD800 + (offset shr 10)).toChar())
            sb.append((0xDC00 + (offset and 0x3FF)).toChar())
        }
        return sb
    }

    private fun toCodePoint(high: Char, low: Char): Int = ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000
}
