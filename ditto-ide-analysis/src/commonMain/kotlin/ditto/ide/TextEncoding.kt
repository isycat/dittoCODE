package ditto.ide

/**
 * The character sets the code editor reads and writes text files in: UTF-8 (most files), UTF-16 where a file begins with
 * its byte-order mark, and ISO 8859-1 for any other bytes, which it reads and writes back unchanged.
 */
enum class TextCharset {
    UTF_8, UTF_16LE, UTF_16BE, ISO_8859_1;

    /** Whether it can hold every character of [text]: UTF-16 all but a lone surrogate, ISO 8859-1 those up to U+00FF. */
    fun canEncode(text: CharSequence): Boolean = when (this) {
        UTF_8, UTF_16LE, UTF_16BE -> wellPaired(text)
        ISO_8859_1 -> text.all { it.code <= 0xFF }
    }

    /**
     * [text] in it, as Java's encoders write it: a character it cannot hold as `?` (a lone surrogate in UTF-16 as U+FFFD).
     * Where a caller wants none so written, it asks [canEncode] first.
     */
    fun encode(text: String): ByteArray = when (this) {
        UTF_8 -> utf8(text)
        UTF_16LE -> utf16(text, bigEndian = false)
        UTF_16BE -> utf16(text, bigEndian = true)
        ISO_8859_1 -> latin1(text)
    }

    /**
     * [length] bytes of [bytes] from [offset] as text, as Java's decoders read them: in UTF-16 a lone surrogate, a high
     * one with the unit after it, or a byte left over read as U+FFFD. UTF-8 is read as given, checked first by the caller.
     */
    fun decode(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): String = when (this) {
        UTF_8 -> bytes.decodeToString(offset, offset + length)
        UTF_16LE -> utf16(bytes, offset, length, bigEndian = false)
        UTF_16BE -> utf16(bytes, offset, length, bigEndian = true)
        ISO_8859_1 -> CharArray(length) { (bytes[offset + it].toInt() and 0xFF).toChar() }.concatToString()
    }

    private companion object {
        const val QUESTION = '?'.code.toByte()

        // A surrogate pair is one character it cannot hold, written as one `?`.
        fun latin1(text: String): ByteArray {
            val out = ByteArray(text.length)
            var at = 0
            var i = 0
            while (i < text.length) {
                val c = text[i]
                out[at++] = if (c.code <= 0xFF) c.code.toByte() else QUESTION
                i += if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
            }
            return if (at == out.size) out else out.copyOf(at)
        }

        fun wellPaired(text: CharSequence): Boolean {
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c.isHighSurrogate()) {
                    if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return false
                    i += 2
                } else if (c.isLowSurrogate()) return false
                else i++
            }
            return true
        }

        fun utf16(text: String, bigEndian: Boolean): ByteArray {
            val out = ByteArray(text.length * 2)
            var i = 0
            var at = 0
            while (i < text.length) {
                val c = text[i]
                // A pair as it is; a lone surrogate as U+FFFD, as Java's UTF-16 encoder writes it.
                val code = when {
                    c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() -> {
                        put(out, at, c.code, bigEndian)
                        at += 2
                        i++
                        text[i].code
                    }
                    c.isSurrogate() -> REPLACEMENT.code
                    else -> c.code
                }
                put(out, at, code, bigEndian)
                at += 2
                i++
            }
            return out
        }

        fun put(out: ByteArray, at: Int, code: Int, bigEndian: Boolean) {
            val high = (code shr 8).toByte()
            val low = code.toByte()
            out[at] = if (bigEndian) high else low
            out[at + 1] = if (bigEndian) low else high
        }

        fun utf16(bytes: ByteArray, offset: Int, length: Int, bigEndian: Boolean): String {
            val out = StringBuilder(length / 2 + 1)
            val end = offset + length
            fun unit(at: Int): Char {
                val first = bytes[at].toInt() and 0xFF
                val second = bytes[at + 1].toInt() and 0xFF
                return (if (bigEndian) (first shl 8) or second else (second shl 8) or first).toChar()
            }
            var at = offset
            while (at + 1 < end) {
                val c = unit(at)
                at += 2
                when {
                    // A high surrogate and the unit after it, a pair or, where that is no low surrogate, one U+FFFD for both.
                    c.isHighSurrogate() -> {
                        if (at + 1 >= end) {
                            // A byte left over after it is read with it.
                            out.append(REPLACEMENT)
                            at = end
                        } else {
                            val next = unit(at)
                            if (next.isLowSurrogate()) out.append(c).append(next) else out.append(REPLACEMENT)
                            at += 2
                        }
                    }
                    c.isLowSurrogate() -> out.append(REPLACEMENT)
                    else -> out.append(c)
                }
            }
            if (at < end) out.append(REPLACEMENT)
            return out.toString()
        }

        const val REPLACEMENT = '�'
    }
}

/** [text] in UTF-8, a lone surrogate written as `?`, as Java writes it: the JDK's own encoder on the JVM. */
internal expect fun utf8(text: String): ByteArray

/** UTF-8 written by hand, a lone surrogate as `?`: what a platform without Java's encoder uses. */
internal fun utf8ByHand(text: String): ByteArray {
    var size = 0
    var i = 0
    while (i < text.length) {
        val c = text[i].code
        size += when {
            c < 0x80 -> 1
            c < 0x800 -> 2
            c in 0xD800..0xDBFF && i + 1 < text.length && text[i + 1].isLowSurrogate() -> { i++; 4 }
            c in 0xD800..0xDFFF -> 1
            else -> 3
        }
        i++
    }
    val out = ByteArray(size)
    var at = 0
    i = 0
    while (i < text.length) {
        val c = text[i].code
        when {
            c < 0x80 -> out[at++] = c.toByte()
            c < 0x800 -> {
                out[at++] = (0xC0 or (c shr 6)).toByte()
                out[at++] = (0x80 or (c and 0x3F)).toByte()
            }
            c in 0xD800..0xDBFF && i + 1 < text.length && text[i + 1].isLowSurrogate() -> {
                val cp = ((c - 0xD800) shl 10) + (text[++i].code - 0xDC00) + 0x10000
                out[at++] = (0xF0 or (cp shr 18)).toByte()
                out[at++] = (0x80 or ((cp shr 12) and 0x3F)).toByte()
                out[at++] = (0x80 or ((cp shr 6) and 0x3F)).toByte()
                out[at++] = (0x80 or (cp and 0x3F)).toByte()
            }
            c in 0xD800..0xDFFF -> out[at++] = '?'.code.toByte()
            else -> {
                out[at++] = (0xE0 or (c shr 12)).toByte()
                out[at++] = (0x80 or ((c shr 6) and 0x3F)).toByte()
                out[at++] = (0x80 or (c and 0x3F)).toByte()
            }
        }
        i++
    }
    return out
}

/** How a text file is written: its character set, and whether it begins with a byte-order mark. */
data class TextEncoding(val charset: TextCharset, val bom: Boolean) {
    /** [lines], each ended but the last by [separator], to [out] as the file would hold them, a line at a time, with no copy of the whole text made. */
    fun write(out: (ByteArray) -> Unit, lines: List<String>, separator: String) {
        if (bom) out(mark)
        val ended = charset.encode(separator)
        for ((i, line) in lines.withIndex()) {
            if (i > 0) out(ended)
            out(charset.encode(line))
        }
    }

    private val mark: ByteArray get() = when (charset) {
        TextCharset.UTF_16LE -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        TextCharset.UTF_16BE -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        else -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }

    /** [text] as the file would hold it. */
    fun encode(text: String): ByteArray {
        val body = charset.encode(text)
        return if (bom) mark + body else body
    }

    /** What the status row calls it, as VS Code does. */
    val label: String get() = when (charset) {
        TextCharset.UTF_8 -> if (bom) "UTF-8 with BOM" else "UTF-8"
        TextCharset.UTF_16LE -> "UTF-16 LE"
        TextCharset.UTF_16BE -> "UTF-16 BE"
        TextCharset.ISO_8859_1 -> "ISO-8859-1"
    }

    companion object {
        val UTF_8 = TextEncoding(TextCharset.UTF_8, bom = false)
    }
}

/** A text file's text as read, and how the file was written. */
class DecodedText(val text: String, val encoding: TextEncoding) {
    companion object {
        /**
         * [bytes] as text, and how they were written: UTF-16 where they begin with its byte-order mark, else UTF-8 (a
         * leading mark noted), else ISO 8859-1, which reads any bytes and writes them back unchanged. Null where they
         * are not text: a NUL among the first 8 KiB.
         */
        fun of(bytes: ByteArray): DecodedText? {
            val first = if (bytes.isNotEmpty()) bytes[0].toInt() and 0xFF else -1
            val second = if (bytes.size > 1) bytes[1].toInt() and 0xFF else -1
            if (first == 0xFF && second == 0xFE) return DecodedText(TextCharset.UTF_16LE.decode(bytes, 2), TextEncoding(TextCharset.UTF_16LE, bom = true))
            if (first == 0xFE && second == 0xFF) return DecodedText(TextCharset.UTF_16BE.decode(bytes, 2), TextEncoding(TextCharset.UTF_16BE, bom = true))
            for (i in 0 until minOf(bytes.size, 8192)) if (bytes[i] == 0.toByte()) return null
            val bom = bytes.size >= 3 && first == 0xEF && second == 0xBB && (bytes[2].toInt() and 0xFF) == 0xBF
            val start = if (bom) 3 else 0
            // Checked as UTF-8 first, then made by String's own decoder, the JDK's fastest (ASCII a block at a time):
            // a 100 MB file in about a fifth of the time the reporting CharsetDecoder took, the same text either way.
            return if (validUtf8(bytes, start)) DecodedText(TextCharset.UTF_8.decode(bytes, start), TextEncoding(TextCharset.UTF_8, bom))
            else DecodedText(TextCharset.ISO_8859_1.decode(bytes), TextEncoding(TextCharset.ISO_8859_1, bom = false))
        }

        /** [text] with its line breaks as the code editor holds them, `\n` alone. */
        fun lines(text: String): String = if ('\r' in text) text.replace("\r\n", "\n").replace('\r', '\n') else text

        /**
         * Whether [bytes] from [start] to [end] are well-formed UTF-8, as a decoder that reports errors reads it (RFC 3629): no
         * overlong forms, no surrogates, nothing past U+10FFFF, no sequence cut short.
         */
        fun validUtf8(bytes: ByteArray, start: Int = 0, end: Int = bytes.size): Boolean {
            var i = start
            fun cont(at: Int) = at < end && (bytes[at].toInt() and 0xC0) == 0x80
            while (i < end) {
                val b = bytes[i].toInt()
                if (b >= 0) {
                    i++
                    continue
                }
                val lead = b and 0xFF
                when {
                    lead in 0xC2..0xDF -> {
                        if (!cont(i + 1)) return false
                        i += 2
                    }
                    lead in 0xE0..0xEF -> {
                        if (!cont(i + 1) || !cont(i + 2)) return false
                        val second = bytes[i + 1].toInt() and 0xFF
                        if (lead == 0xE0 && second < 0xA0) return false
                        if (lead == 0xED && second > 0x9F) return false
                        i += 3
                    }
                    lead in 0xF0..0xF4 -> {
                        if (!cont(i + 1) || !cont(i + 2) || !cont(i + 3)) return false
                        val second = bytes[i + 1].toInt() and 0xFF
                        if (lead == 0xF0 && second < 0x90) return false
                        if (lead == 0xF4 && second > 0x8F) return false
                        i += 4
                    }
                    else -> return false
                }
            }
            return true
        }
    }
}
