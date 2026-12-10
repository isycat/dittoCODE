package ditto.ide.code

import org.jetbrains.skia.shaper.IcuBidiRunIterator

// Java's answers from UnicodeTables; the embedding levels by ICU's bidi algorithm (Skia's), which Java's Bidi follows too.
internal actual object Unicode {
    actual fun isMark(cp: Int): Boolean = inRanges(UnicodeTables.MARKS, cp)

    // Java's isWhitespace: a space, line or paragraph separator other than the no-break ones, or a tab, line feed, vertical
    // tab, form feed, carriage return or file, group, record or unit separator; isISOControl: U+0000-001F and U+007F-009F.
    actual fun isSpaceOrControl(cp: Int): Boolean {
        if (cp in 0..0x1F || cp in 0x7F..0x9F) return true
        if (cp > 0xFFFF || cp == 0xA0 || cp == 0x2007 || cp == 0x202F) return false
        return when (cp.toChar().category) {
            CharCategory.SPACE_SEPARATOR, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR -> true
            else -> false
        }
    }

    // Cf: the BMP's by its category, the rest (the Unicode data's Cf code points above U+FFFF) listed.
    actual fun isFormat(cp: Int): Boolean = if (cp <= 0xFFFF) cp.toChar().category == CharCategory.FORMAT else
        cp == 0x110BD || cp == 0x110CD || cp in 0x13430..0x1343F || cp in 0x1BCA0..0x1BCA3 || cp in 0x1D173..0x1D17A || cp == 0xE0001 || cp in 0xE0020..0xE007F

    actual fun script(cp: Int): String? = scriptName(cp).takeIf { it != "COMMON" && it != "INHERITED" }

    actual fun bidiLevels(text: String): ByteArray? {
        if (text.isEmpty()) return null
        val levels = ByteArray(text.length)
        var start = 0
        var mixed = false
        val runs = IcuBidiRunIterator(text, 0)
        try {
            while (runs.hasNext()) {
                val run = runs.next()
                if (run.level != 0) mixed = true
                levels.fill(run.level.toByte(), start, run.end)
                start = run.end
            }
        } finally {
            runs.close()
        }
        return if (mixed) levels else null
    }

    actual fun nfc(text: String): String = Nfc.normalize(text)
}
