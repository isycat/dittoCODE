package ditto.ide.code

import org.jetbrains.skia.shaper.IcuBidiRunIterator

/** What the code view's shaping reads of Unicode, as Java's Character has it ([UnicodeTables], made from the JDK's own). */
object Unicode {
    /** Whether [cp] is a mark: non-spacing, enclosing or spacing combining (Mn, Me, Mc). */
    fun isMark(cp: Int): Boolean = cp >= 0x300 && inRanges(UnicodeTables.MARKS, cp)

    /**
     * Whether [cp] is white space or a control character. Java's isWhitespace: a space, line or paragraph separator other than
     * the no-break ones, or a tab, line feed, vertical tab, form feed, carriage return or file, group, record or unit
     * separator; isISOControl: U+0000-001F and U+007F-009F.
     */
    fun isSpaceOrControl(cp: Int): Boolean {
        if (cp in 0..0x1F || cp in 0x7F..0x9F) return true
        if (cp > 0xFFFF || cp == 0xA0 || cp == 0x2007 || cp == 0x202F) return false
        return when (cp.toChar().category) {
            CharCategory.SPACE_SEPARATOR, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR -> true
            else -> false
        }
    }

    /** Whether [cp] is a format character (Cf: joiners, direction marks, tags): the BMP's by its category, the rest listed. */
    fun isFormat(cp: Int): Boolean = if (cp <= 0xFFFF) cp.toChar().category == CharCategory.FORMAT else
        cp == 0x110BD || cp == 0x110CD || cp in 0x13430..0x1343F || cp in 0x1BCA0..0x1BCA3 || cp in 0x1D173..0x1D17A || cp == 0xE0001 || cp in 0xE0020..0xE007F

    /** [cp]'s script as Java names it (`LATIN`); null for COMMON and INHERITED, which every script shares. */
    fun script(cp: Int): String? = scriptName(cp).takeIf { it != "COMMON" && it != "INHERITED" }

    /** Each character's embedding level in a left-to-right paragraph, by ICU's bidi algorithm (Skia's); null where all of [text] runs left to right. */
    fun bidiLevels(text: String): ByteArray? {
        // Every character that runs right to left, and every one that embeds, is past the Latin, Greek, Cyrillic and Armenian ones.
        if (text.none { it >= '\u0590' }) return null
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

    /** [text] in Unicode's canonical composition (NFC), as java.text.Normalizer makes it. */
    fun nfc(text: String): String = Nfc.normalize(text)
}

/** Where [cp] falls in [ranges] (first and last of each range, in order). */
internal fun inRanges(ranges: IntArray, cp: Int): Boolean {
    var low = 0
    var high = ranges.size / 2 - 1
    while (low <= high) {
        val middle = (low + high) ushr 1
        when {
            cp < ranges[middle * 2] -> high = middle - 1
            cp > ranges[middle * 2 + 1] -> low = middle + 1
            else -> return true
        }
    }
    return false
}

/** The name of [cp]'s script in [UnicodeTables.SCRIPTS]. */
internal fun scriptName(cp: Int): String {
    val starts = UnicodeTables.SCRIPTS
    var low = 0
    var high = starts.size / 2 - 1
    while (low < high) {
        val middle = (low + high + 1) ushr 1
        if (starts[middle * 2] <= cp) low = middle else high = middle - 1
    }
    return UnicodeTables.SCRIPT_NAMES[starts[low * 2 + 1]]
}
