package ditto.ide.textmate

import kotlin.jvm.JvmField
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** A capture of a match, its [start] and [end] in UTF-16 units of the line, as VS Code's scanner gives them. */
class Capture(@JvmField val start: Int, @JvmField val end: Int) {
    val length: Int get() = end - start
}

/**
 * A line as the regular expressions read it: its text in UTF-8, as Oniguruma reads it in VS Code, with the way back from
 * byte offsets to the line's UTF-16 ones. One is made for each line read, and the scanners keep what they found in it.
 */
class OnigString(val content: String) {
    val bytes: ByteArray

    /** For each byte, the UTF-16 offset it begins; null for an all-ASCII line, where the two are the same. */
    private val charOf: IntArray?

    /** For each UTF-16 offset, the byte it begins at. */
    private val byteOf: IntArray?

    init {
        val length = content.length
        var size = 0
        var i = 0
        while (i < length) {
            val cp = codePointAt(content, i)
            size += width(cp)
            i += if (cp >= 0x10000) 2 else 1
        }
        if (size == length) {
            bytes = ByteArray(length) { content[it].code.toByte() }
            charOf = null
            byteOf = null
        } else {
            // As vscode-oniguruma writes a line: UTF-8, a surrogate without its pair in three bytes of its own; here those
            // of U+FFFD, the character standing for one that cannot be, as joni searches the surrogate's own for ever.
            val out = ByteArray(size)
            val chars = IntArray(size + 1)
            val toBytes = IntArray(length + 1)
            var b = 0
            i = 0
            while (i < length) {
                val cp = codePointAt(content, i)
                val units = if (cp >= 0x10000) 2 else 1
                val width = width(cp)
                when (width) {
                    1 -> out[b] = cp.toByte()
                    2 -> {
                        out[b] = (0xC0 or (cp shr 6)).toByte()
                        out[b + 1] = (0x80 or (cp and 0x3F)).toByte()
                    }
                    3 -> if (cp in 0xD800..0xDFFF) {
                        out[b] = 0xEF.toByte()
                        out[b + 1] = 0xBF.toByte()
                        out[b + 2] = 0xBD.toByte()
                    } else {
                        out[b] = (0xE0 or (cp shr 12)).toByte()
                        out[b + 1] = (0x80 or ((cp shr 6) and 0x3F)).toByte()
                        out[b + 2] = (0x80 or (cp and 0x3F)).toByte()
                    }
                    else -> {
                        out[b] = (0xF0 or (cp shr 18)).toByte()
                        out[b + 1] = (0x80 or ((cp shr 12) and 0x3F)).toByte()
                        out[b + 2] = (0x80 or ((cp shr 6) and 0x3F)).toByte()
                        out[b + 3] = (0x80 or (cp and 0x3F)).toByte()
                    }
                }
                for (k in 0 until width) chars[b + k] = i
                for (k in 0 until units) toBytes[i + k] = b
                b += width
                i += units
            }
            chars[b] = length
            toBytes[length] = b
            bytes = out
            charOf = chars
            byteOf = toBytes
        }
    }

    /** The code point at [i] of [text], as Java's String.codePointAt reads it: a surrogate without its pair stands alone. */
    private fun codePointAt(text: String, i: Int): Int {
        val high = text[i]
        if (high.isHighSurrogate() && i + 1 < text.length) {
            val low = text[i + 1]
            if (low.isLowSurrogate()) return 0x10000 + ((high.code - 0xD800) shl 10) + (low.code - 0xDC00)
        }
        return high.code
    }

    private fun width(cp: Int): Int = when {
        cp < 0x80 -> 1
        cp < 0x800 -> 2
        cp < 0x10000 -> 3
        else -> 4
    }

    fun charOffset(byte: Int): Int = charOf?.get(byte) ?: byte

    /** Whether the line holds the character VS Code makes unmatchable anchors of, as no ordinary text does. */
    val hasNever: Boolean = OnigScanner.NEVER in content
    fun byteOffset(char: Int): Int = byteOf?.get(char.coerceIn(0, content.length)) ?: char

    internal val cache = HashMap<Any, Any>(4)
}

/** What a scanner found: which of its expressions matched first, and its captures. */
class ScanResult(@JvmField val index: Int, @JvmField val captures: Array<Capture>)

/**
 * Several regular expressions searched together, as VS Code's Oniguruma scanner searches a rule's patterns: the match
 * that begins first wins, the earlier expression where two begin at once. Expressions are Oniguruma's (Ruby syntax,
 * captures for named groups too), read by joni where there is one (the JVM), else by Oniguruma; one that fails to
 * compile never matches, as in VS Code, where the grammar's other patterns still work.
 */
class OnigScanner(sources: List<String>) {
    private val regexes: Array<JoniExpression?> = Array(sources.size) { i -> compile(sources[i]) }

    /**
     * For each expression joni cannot read, Oniguruma's own compiled copy of it; null where joni reads it. They are let
     * go in Oniguruma's memory once this scanner is, as the end expressions made for each text a rule began with are.
     */
    private val native: Array<OnigurumaExpression?> = Array(sources.size) { i -> if (regexes[i] == null) Oniguruma.compile(sources[i]) else null }

    /**
     * For each expression with alternatives that can never match (`(^|\G)` searched where `\G` is not allowed, which
     * VS Code makes unmatchable), the same expression without them, which joni searches far faster where it can see
     * the rest is anchored; used only on lines without the unmatchable character itself, where it finds the same.
     */
    private val fast: Array<JoniExpression?> = Array(sources.size) { i -> withoutNeverBranches(sources[i])?.let(::compile) }

    /** Which expressions begin with or depend on where the search starts (`\G`), whose results cannot be reused. */
    private val anchored = BooleanArray(sources.size) { "\\G" in sources[it] }

    /** Each expression's last search in a line: from where, how far it looked, and what it found (null for nothing). */
    private class Last(var from: Int, var found: Int, var region: Array<Capture>?, var limit: Int = Int.MAX_VALUE)

    fun findNextMatch(string: OnigString, startPosition: Int): ScanResult? {
        val bytes = string.bytes
        val start = string.byteOffset(startPosition)
        @Suppress("UNCHECKED_CAST")
        val lasts = string.cache.getOrPut(this) { arrayOfNulls<Last>(regexes.size) } as Array<Last?>
        var bestIndex = -1
        var bestStart = Int.MAX_VALUE
        var bestCaptures: Array<Capture>? = null
        for (i in regexes.indices) {
            val regex = regexes[i]
            if (regex == null && native[i] == null) continue
            // Only a match beginning before the best so far can win, an earlier expression winning a tie: the search
            // need look no further, which VS Code's scanner does not know and the IDE's does.
            val range = if (bestIndex >= 0) bestStart else bytes.size
            val last = lasts[i]
            // A search from earlier that found a match at or after this start finds it again; one that found nothing
            // as far as it looked finds nothing that far.
            if (last != null && !anchored[i] && last.from <= start && (if (last.found < 0) range <= last.limit else last.found >= start)) {
                if (last.found >= 0 && last.found < bestStart) {
                    bestStart = last.found
                    bestIndex = i
                    bestCaptures = last.region
                }
                continue
            }
            var at: Int
            val captures: Array<Capture>?
            val limit: Int
            if (regex != null) {
                val chosen = fast[i]?.takeIf { !string.hasNever } ?: regex
                val found = Joni.search(chosen, bytes, start, range)
                at = found?.get(0) ?: -1
                captures = found?.let { captures(string, it) }
                limit = range
            } else {
                val found = Oniguruma.search(native[i]!!, bytes, start)
                at = found?.get(0) ?: -1
                captures = found?.let { captures(string, it) }
                limit = bytes.size
            }
            val record = last ?: Last(0, 0, null).also { lasts[i] = it }
            record.from = start
            record.found = at
            record.limit = limit
            record.region = captures
            if (at >= 0 && at < bestStart) {
                bestStart = at
                bestIndex = i
                bestCaptures = captures
            }
            if (at == start) break
        }
        return if (bestIndex < 0) null else ScanResult(bestIndex, bestCaptures!!)
    }

    /** Each capture's byte offsets ([pairs]: start and end, -1 for one that took nothing) as the line's UTF-16 ones. */
    private fun captures(string: OnigString, pairs: IntArray): Array<Capture> =
        Array(pairs.size / 2) { g -> if (pairs[2 * g] < 0) Capture(0, 0) else Capture(string.charOffset(pairs[2 * g]), string.charOffset(pairs[2 * g + 1])) }

    companion object {
        /** The character VS Code puts where an anchor is not allowed, so that it never matches. */
        const val NEVER = '\uFFFF'

        /**
         * [source] without the alternatives that are only an escaped [NEVER], and without the `|` beside each; null where
         * it has none to take out. Character classes and escapes are read past; a group whose only alternative it is
         * keeps it.
         */
        fun withoutNeverBranches(source: String): String? {
            if (NEVER !in source) return null
            val removals = ArrayList<IntRange>()
            // Where the current alternative began, for each group open, innermost last.
            val starts = ArrayList<Int>()
            starts += 0
            var i = 0
            val n = source.length
            fun branchEndsAt(at: Int) = at >= n || source[at] == '|' || source[at] == ')'
            while (i < n) {
                val c = source[i]
                when {
                    c == '\\' && i + 1 < n && source[i + 1] == NEVER -> {
                        val start = starts.last()
                        if (start == i && branchEndsAt(i + 2)) {
                            when {
                                i + 2 < n && source[i + 2] == '|' -> removals += i..i + 2
                                i > 0 && source[i - 1] == '|' -> removals += i - 1..i + 1
                            }
                        }
                        i += 2
                    }
                    c == '\\' -> i += 2
                    c == '[' -> {
                        // A character class, nested ones and escapes inside it read past.
                        var depth = 0
                        while (i < n) {
                            val d = source[i]
                            if (d == '\\') { i += 2; continue }
                            if (d == '[') depth++
                            if (d == ']') { depth--; if (depth == 0) { i++; break } }
                            i++
                        }
                    }
                    c == '(' -> {
                        var j = i + 1
                        if (j < n && source[j] == '?') {
                            j++
                            // Past the group's kind: `(?:`, `(?=`, `(?!`, `(?>`, `(?<=`, `(?<!`, `(?<name>`, `(?i:`, `(?#…)`.
                            if (j < n && source[j] == '#') {
                                while (j < n && source[j] != ')') j++
                                i = j + 1
                                continue
                            }
                            if (j < n && source[j] == '<' && j + 1 < n && source[j + 1] != '=' && source[j + 1] != '!') {
                                while (j < n && source[j] != '>') j++
                                j++
                            } else {
                                while (j < n && source[j] !in ":=!>)") {
                                    if (source[j] == '<') { j++; continue }
                                    j++
                                }
                                if (j < n && source[j] != ')') j++
                            }
                        }
                        starts += j
                        i = j
                    }
                    c == ')' -> {
                        if (starts.size > 1) starts.removeAt(starts.lastIndex)
                        i++
                    }
                    c == '|' -> {
                        starts[starts.lastIndex] = i + 1
                        i++
                    }
                    else -> i++
                }
            }
            if (removals.isEmpty()) return null
            val out = StringBuilder(source)
            for (range in removals.sortedByDescending { it.first }) out.deleteRange(range.first, range.last + 1)
            return out.toString()
        }

        private val compiledLock = SynchronizedObject()
        private val compiled = HashMap<String, Any>()
        private val FAILED = Any()

        /** [source] compiled, once for every grammar that uses it; null where joni cannot read it (or there is no joni). */
        fun compile(source: String): JoniExpression? {
            synchronized(compiledLock) { compiled[source] }?.let { return it as? JoniExpression }
            // Compiled outside the lock, as threads warming other grammars compile at once; a race compiles one twice.
            val made = Joni.compile(source) ?: FAILED
            synchronized(compiledLock) {
                // End patterns with back-references make one expression per text they closed; the cache never grows without bound.
                if (compiled.size > 20_000) compiled.clear()
                compiled[source] = made
            }
            return made as? JoniExpression
        }
    }
}
