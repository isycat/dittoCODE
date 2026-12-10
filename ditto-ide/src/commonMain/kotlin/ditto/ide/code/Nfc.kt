package ditto.ide.code

/**
 * Unicode's canonical composition (NFC, UAX #15) over [CombiningClasses], [Decompositions] and [Compositions], made from
 * the JDK's, so it gives what java.text.Normalizer gives (UnicodeTablesTest checks every code point): text decomposed,
 * its marks put in canonical order, then composed again.
 */
internal object Nfc {
    fun normalize(text: String): String {
        // Below U+0300 every character is its own composition and none composes with what follows.
        var first = 0
        while (first < text.length && text[first] < '̀') first++
        if (first == text.length) return text
        // From the character before, which a mark may compose onto.
        if (first > 0) first--

        var points = IntArray(text.length - first + 8)
        var n = 0
        fun add(cp: Int) {
            if (n == points.size) points = points.copyOf(n * 2)
            points[n++] = cp
        }
        var i = first
        while (i < text.length) {
            val cp = codePointAt(text, i)
            i += if (cp >= 0x10000) 2 else 1
            if (cp in HANGUL_FIRST..HANGUL_LAST) {
                val s = cp - HANGUL_FIRST
                add(LEAD + s / (VOWELS * TRAILS))
                add(VOWEL + s % (VOWELS * TRAILS) / TRAILS)
                if (s % TRAILS != 0) add(TRAIL + s % TRAILS)
                continue
            }
            val at = Decompositions.CODE_POINTS.search(cp)
            if (at < 0) {
                add(cp)
                continue
            }
            val decomposed = DecomposedText.TEXT
            var k = if (at == 0) 0 else Decompositions.ENDS[at - 1]
            val end = Decompositions.ENDS[at]
            while (k < end) {
                val part = codePointAt(decomposed, k)
                k += if (part >= 0x10000) 2 else 1
                add(part)
            }
        }

        // Canonical order: each run of marks by combining class, a stable sort.
        for (m in 1 until n) {
            val cp = points[m]
            val cc = combiningClass(cp)
            if (cc == 0) continue
            var j = m
            while (j > 0 && combiningClass(points[j - 1]) > cc) {
                points[j] = points[j - 1]
                j--
            }
            points[j] = cp
        }

        // Composed: each mark onto the last starter where nothing between blocks it (Unicode's sample composition).
        var starterAt = 0
        var starter = points[0]
        var lastClass = combiningClass(starter).let { if (it != 0) 256 else 0 }
        var out = 1
        for (m in 1 until n) {
            val cp = points[m]
            val cc = combiningClass(cp)
            val composed = compose(starter, cp)
            if (composed >= 0 && (lastClass < cc || lastClass == 0)) {
                points[starterAt] = composed
                starter = composed
                continue
            }
            if (cc == 0) {
                starterAt = out
                starter = cp
            }
            lastClass = cc
            points[out++] = cp
        }

        val result = StringBuilder(first + out + 8)
        result.append(text, 0, first)
        for (m in 0 until out) result.appendCodePointOf(points[m])
        return result.toString()
    }

    /** What [first] and [second] compose to, or -1 where they do not. */
    private fun compose(first: Int, second: Int): Int {
        if (first in LEAD until LEAD + LEADS && second in VOWEL until VOWEL + VOWELS) {
            return HANGUL_FIRST + ((first - LEAD) * VOWELS + (second - VOWEL)) * TRAILS
        }
        if (first in HANGUL_FIRST..HANGUL_LAST && (first - HANGUL_FIRST) % TRAILS == 0 && second in TRAIL + 1 until TRAIL + TRAILS) {
            return first + (second - TRAIL)
        }
        val key = (first.toLong() shl 21) or second.toLong()
        val pairs = Compositions.PAIRS
        var low = 0
        var high = pairs.size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            when {
                pairs[middle] < key -> low = middle + 1
                pairs[middle] > key -> high = middle - 1
                else -> return Compositions.COMPOSED[middle]
            }
        }
        return -1
    }

    private fun combiningClass(cp: Int): Int {
        if (cp < 0x300) return 0
        val ranges = CombiningClasses.RANGES
        var low = 0
        var high = ranges.size / 3 - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            when {
                cp < ranges[middle * 3] -> high = middle - 1
                cp > ranges[middle * 3 + 1] -> low = middle + 1
                else -> return ranges[middle * 3 + 2]
            }
        }
        return 0
    }

    // Hangul's syllables, composed by arithmetic (Unicode 3.12).
    private const val HANGUL_FIRST = 0xAC00
    private const val HANGUL_LAST = 0xD7A3
    private const val LEAD = 0x1100
    private const val VOWEL = 0x1161
    private const val TRAIL = 0x11A7
    private const val LEADS = 19
    private const val VOWELS = 21
    private const val TRAILS = 28
}
