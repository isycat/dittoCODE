package ditto.ide.code

/**
 * What the find bar looks for: [text] as written, or as a regular expression (Java's, as IntelliJ's find takes, `^` and
 * `$` at each line); its letters' case as written or not; and whole words only, a match standing between characters
 * that are not part of a name.
 */
data class FindQuery(val text: String, val matchCase: Boolean = false, val words: Boolean = false, val regex: Boolean = false)

/** Searching text for a [FindQuery], and what each match is replaced by, as IntelliJ's find and replace work them out. */
object CodeFind {
    /** The most matches found at once; past it the find bar says there are more, as VS Code stops at its own count. */
    const val LIMIT = 20_000

    /**
     * Where a query matches: [starts] and [ends] of each match, in the order of the text, at most [LIMIT] of them, and
     * [more] where there are others past it; [error] where the query is a regular expression that does not read.
     */
    class Found(val starts: IntArray, val ends: IntArray, val more: Boolean = false, val error: String? = null) {
        val size: Int get() = starts.size

        /** The first match that starts at or after [offset], round to the first; -1 with none. */
        fun atOrAfter(offset: Int): Int {
            if (size == 0) return -1
            val at = firstFrom(offset)
            return if (at == size) 0 else at
        }

        /** The last match that starts before [offset], round to the last; -1 with none. */
        fun before(offset: Int): Int {
            if (size == 0) return -1
            val at = firstFrom(offset)
            return if (at == 0) size - 1 else at - 1
        }

        /** The index of the first match starting at or after [offset]; [size] with none. */
        private fun firstFrom(offset: Int): Int {
            var low = 0
            var high = size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (starts[mid] < offset) low = mid + 1 else high = mid
            }
            return low
        }

        /** The match running from [start] to [end], if one does; -1 otherwise. */
        fun indexOf(start: Int, end: Int): Int {
            val at = starts.search(start)
            return if (at >= 0 && ends[at] == end) at else -1
        }

        companion object {
            val NONE = Found(IntArray(0), IntArray(0))
        }
    }

    /** [query]'s pattern; null for an empty query; a [FindSyntaxException] where a regular expression does not read. */
    internal fun pattern(query: FindQuery): FindPattern? {
        if (query.text.isEmpty()) return null
        return findPattern(if (query.regex) query.text else quotedPattern(query.text), ignoreCase = !query.matchCase)
    }

    /** Where [query] matches in [text], between [from] and [to] where only part of it is searched. */
    fun search(text: CharSequence, query: FindQuery, from: Int = 0, to: Int = text.length): Found {
        val pattern = try {
            pattern(query) ?: return Found.NONE
        } catch (failure: FindSyntaxException) {
            return Found(IntArray(0), IntArray(0), error = failure.description)
        }
        return search(text, query, pattern, LIMIT, from, to)
    }

    /** Where compiled [pattern] for [query] matches in [text] (up to [limit] matches), between [from] and [to]. */
    internal fun search(text: CharSequence, query: FindQuery, pattern: FindPattern, limit: Int = LIMIT, from: Int = 0, to: Int = text.length): Found {
        // Its bounds see past the part searched, so `^`, `$`, `\b` and look-arounds read the text as it stands.
        val matcher = pattern.matcher(text).region(from, to)
        val starts = IntArrayBuilder()
        val ends = IntArrayBuilder()
        // After an empty match the next search starts a character on, as Matcher.find does, so it is not found again.
        while (matcher.find()) {
            val start = matcher.start()
            val end = matcher.end()
            if (query.words && !wholeWord(text, start, end)) continue
            if (starts.size == limit) return Found(starts.toArray(), ends.toArray(), more = true)
            starts += start
            ends += end
        }
        return Found(starts.toArray(), ends.toArray())
    }

    /**
     * Whether [query] matches anywhere in a text, made once for many short texts (a table's cells); null for an empty
     * query. Throws [FindSyntaxException] where a regular expression does not read.
     */
    fun matches(query: FindQuery): ((CharSequence) -> Boolean)? {
        val matcher = (pattern(query) ?: return null).matcher("")
        return { text ->
            matcher.reset(text)
            var found = false
            while (!found && matcher.find()) found = !query.words || wholeWord(text, matcher.start(), matcher.end())
            found
        }
    }

    /**
     * Replaces every match of [query] in a text by [replacement] (as [replacement] reads it for one match), made once
     * for many short texts (a table's cells): the text replaced, or null where nothing in it matches. Null for an
     * empty query; throws [FindSyntaxException] where a regular expression does not read.
     */
    fun replacer(query: FindQuery, replacement: String): ((String) -> String?)? {
        val matcher = (pattern(query) ?: return null).matcher("")
        val put = if (query.regex) escapes(replacement) else quotedReplacement(replacement)
        return { text ->
            matcher.reset(text)
            var out: StringBuilder? = null
            while (matcher.find()) {
                if (query.words && !wholeWord(text, matcher.start(), matcher.end())) continue
                if (out == null) out = StringBuilder(text.length + replacement.length)
                matcher.appendReplacement(out, put)
            }
            out?.let { matcher.appendTail(it).toString() }
        }
    }

    /** Whether [start] to [end] of [text] stands alone as a word: no part of a name runs on into it either side. */
    private fun wholeWord(text: CharSequence, start: Int, end: Int): Boolean {
        if (start > 0 && start < text.length && isIdentifierPart(text[start - 1]) && isIdentifierPart(text[start])) return false
        if (end < text.length && end > start && isIdentifierPart(text[end]) && isIdentifierPart(text[end - 1])) return false
        return true
    }

    /**
     * What the match of [query] from [start] to [end] in [text] is replaced by: [replacement] as written, or for a
     * regular expression with its groups put in (`$1`, `${name}`) and `\n` and `\t` as a line break and a tab.
     * Invalid group references or trailing escapes fall back to [replacement] verbatim rather than throwing.
     */
    fun replacement(text: CharSequence, query: FindQuery, start: Int, end: Int, replacement: String): String =
        matchReplacer(text, query)(start, end, replacement)

    /**
     * Reusable per-match replacement function for [query] over [text]: compiles the regex pattern and allocates one
     * matcher once instead of recompiling or copying the text prefix before every match during Replace All.
     */
    fun matchReplacer(text: CharSequence, query: FindQuery): (start: Int, end: Int, replacement: String) -> String {
        if (!query.regex) return { _, _, replacement -> replacement }
        val pattern = try {
            pattern(query)
        } catch (_: FindSyntaxException) {
            null
        } ?: return { _, _, replacement -> replacement }
        val matcher = pattern.matcher(text)
        var lastRaw: String? = null
        var lastEscaped = ""
        return { start, end, replacement ->
            val escaped = if (replacement == lastRaw) lastEscaped else escapes(replacement).also {
                lastRaw = replacement
                lastEscaped = it
            }
            matcher.region(start, text.length)
            if (!matcher.lookingAt() || matcher.end() != end) {
                replacement
            } else {
                try {
                    matcher.expandReplacement(escaped)
                } catch (_: IllegalArgumentException) {
                    replacement
                } catch (_: IndexOutOfBoundsException) {
                    replacement
                }
            }
        }
    }

    /** `\n` and `\t` as the characters they stand for; every other escape left for the replacement to read. */
    private fun escapes(replacement: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < replacement.length) {
            val c = replacement[i]
            if (c == '\\' && i + 1 < replacement.length) {
                when (replacement[i + 1]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    else -> out.append(c).append(replacement[i + 1])
                }
                i += 2
                continue
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private class IntArrayBuilder {
        private var data = IntArray(16)
        var size = 0
            private set

        operator fun plusAssign(value: Int) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = value
        }

        fun toArray(): IntArray = data.copyOf(size)
    }
}
