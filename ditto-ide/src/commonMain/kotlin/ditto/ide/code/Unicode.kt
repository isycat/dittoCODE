package ditto.ide.code

/** What the code view's shaping reads of Unicode: Java's Character and Bidi on the JVM, the same answers natively ([UnicodeTables]). */
internal expect object Unicode {
    /** Whether [cp] is a mark: non-spacing, enclosing or spacing combining (Mn, Me, Mc). */
    fun isMark(cp: Int): Boolean

    /** Whether [cp] is white space or a control character (Java's Character.isWhitespace or isISOControl). */
    fun isSpaceOrControl(cp: Int): Boolean

    /** Whether [cp] is a format character (Cf: joiners, direction marks, tags), as Java's Character.getType says. */
    fun isFormat(cp: Int): Boolean

    /** [cp]'s script as Java names it (`LATIN`); null for COMMON and INHERITED, which every script shares. */
    fun script(cp: Int): String?

    /** Each character's embedding level in a left-to-right paragraph; null where all of [text] runs left to right. */
    fun bidiLevels(text: String): ByteArray?

    /** [text] in Unicode's canonical composition (NFC), as java.text.Normalizer makes it ([Nfc] natively). */
    fun nfc(text: String): String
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
