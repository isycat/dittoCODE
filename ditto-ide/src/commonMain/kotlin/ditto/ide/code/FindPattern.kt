package ditto.ide.code

/** A search pattern that does not read; [description] says what is wrong with it. */
class FindSyntaxException(val description: String) : IllegalArgumentException(description)

/**
 * A compiled search pattern: Java's regular expressions on the JVM, where the code editor was made, and Kotlin's engine of
 * the same syntax everywhere else ([kotlinFindPattern]).
 */
internal interface FindPattern {
    /** A matcher over [text], its region the whole text. */
    fun matcher(text: CharSequence): FindMatcher
}

/** [source] compiled, case-insensitive (Unicode case folding) where [ignoreCase], `^` and `$` at every line; throws [FindSyntaxException] where it does not read. */
internal expect fun findPattern(source: String, ignoreCase: Boolean): FindPattern

/** Matches of a [FindPattern] in a text, found one after another as Java's `Matcher` finds them. */
internal interface FindMatcher {
    /** Searches from [from] to [to] only, the text beyond still seen by `^`, `\b` and look-arounds; starts again from [from]. */
    fun region(from: Int, to: Int): FindMatcher

    /** Searches [text] whole from its start. */
    fun reset(text: CharSequence): FindMatcher

    /** Finds the next match, after the last one (one character on after an empty match); whether there is one. */
    fun find(): Boolean

    /** Whether a match starts at the region's start; it is then the current match. */
    fun lookingAt(): Boolean

    /** Where the current match starts. */
    fun start(): Int

    /** Where the current match ends. */
    fun end(): Int

    /** Appends the text since the last replacement or the text's start, then the current match replaced by [replacement] (`$1`, `${name}`, `\` escapes a character). */
    fun appendReplacement(out: StringBuilder, replacement: String)

    /** Expands [replacement] for the current match alone (`$1`, `${name}`, `\` escapes), without copying text before the match. */
    fun expandReplacement(replacement: String): String

    /** Appends the text after the last replacement. */
    fun appendTail(out: StringBuilder): StringBuilder
}

/** [text] as a pattern that matches exactly it. */
internal fun quotedPattern(text: String): String = Regex.escape(text)

/** [text] as a replacement that puts in exactly it, no `$` or `\` read. */
internal fun quotedReplacement(text: String): String {
    if ('\\' !in text && '$' !in text) return text
    val out = StringBuilder(text.length + 4)
    for (c in text) {
        if (c == '\\' || c == '$') out.append('\\')
        out.append(c)
    }
    return out.toString()
}

/** [findPattern] by Kotlin's own regular expressions. */
internal fun kotlinFindPattern(source: String, ignoreCase: Boolean): FindPattern {
    val options = if (ignoreCase) setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE) else setOf(RegexOption.MULTILINE)
    val regex = try {
        Regex(source, options)
    } catch (failure: IllegalArgumentException) {
        throw FindSyntaxException(failure.message ?: "the pattern does not read")
    }
    return object : FindPattern {
        override fun matcher(text: CharSequence): FindMatcher = KotlinFindMatcher(regex, text)
    }
}

// The engine has no region with transparent bounds: the text is searched whole from the region's start, and a match that
// would run past the region's end is not one (the text beyond is seen by what looks ahead, as Java's transparent bounds).
private class KotlinFindMatcher(private val regex: Regex, private var text: CharSequence) : FindMatcher {
    private var from = 0
    private var to = text.length
    private var next = 0
    private var current: MatchResult? = null
    private var appended = 0

    override fun region(from: Int, to: Int): FindMatcher = apply {
        this.from = from
        this.to = to
        restart()
    }

    override fun reset(text: CharSequence): FindMatcher = apply {
        this.text = text
        from = 0
        to = text.length
        restart()
    }

    private fun restart() {
        next = from
        current = null
        appended = 0
    }

    override fun find(): Boolean {
        current = null
        var at = next
        while (at <= to) {
            val found = regex.find(text, at) ?: return false
            if (found.range.first > to) return false
            if (found.range.last + 1 <= to) {
                current = found
                next = if (found.range.isEmpty()) found.range.first + 1 else found.range.last + 1
                return true
            }
            // A match running past the region's end: a shorter one may start here, which this engine cannot ask for.
            at = found.range.first + 1
        }
        return false
    }

    override fun lookingAt(): Boolean {
        val found = regex.matchAt(text, from)?.takeIf { it.range.last + 1 <= to }
        current = found
        if (found != null) next = if (found.range.isEmpty()) found.range.first + 1 else found.range.last + 1
        return found != null
    }

    override fun start(): Int = (current ?: error("no match")).range.first

    override fun end(): Int = (current ?: error("no match")).range.last + 1

    override fun appendReplacement(out: StringBuilder, replacement: String) {
        val match = current ?: error("no match")
        out.append(text, appended, match.range.first)
        expandReplacement(out, match, replacement)
        appended = match.range.last + 1
    }

    override fun expandReplacement(replacement: String): String {
        val match = current ?: error("no match")
        val out = StringBuilder(replacement.length)
        expandReplacement(out, match, replacement)
        return out.toString()
    }

    override fun appendTail(out: StringBuilder): StringBuilder = out.append(text, appended, text.length)
}

// A replacement as Java's Matcher reads it: `$n` the group n (as many digits as name a group), `${name}` a named group,
// `\` takes the next character as it is.
private fun expandReplacement(out: StringBuilder, match: MatchResult, replacement: String) = expandReplacement(
    out,
    replacement,
    match.groups.size - 1,
    groupByIndex = { match.groups[it]?.value },
    groupByName = { name ->
        (match.groups as? MatchNamedGroupCollection)?.get(name)?.value
            ?: throw IllegalArgumentException("No group with name {$name}")
    },
)

/**
 * Shared `$n` / `${name}` / `\` replacement expander matching Java's `Matcher.appendReplacement` without copying any text
 * before the match. [groupCount] is the highest valid capturing group index (excluding group 0).
 */
internal fun expandReplacement(
    out: StringBuilder,
    replacement: String,
    groupCount: Int,
    groupByIndex: (Int) -> String?,
    groupByName: (String) -> String?,
) {
    var i = 0
    while (i < replacement.length) {
        val c = replacement[i++]
        when {
            c == '\\' -> {
                if (i == replacement.length) throw IllegalArgumentException("character to be escaped is missing")
                out.append(replacement[i++])
            }
            c == '$' -> {
                if (i == replacement.length) throw IllegalArgumentException("Illegal group reference: group index is missing")
                if (replacement[i] == '{') {
                    val close = replacement.indexOf('}', i)
                    if (close < 0) throw IllegalArgumentException("named capturing group is missing trailing '}'")
                    val name = replacement.substring(i + 1, close)
                    groupByName(name)?.let(out::append)
                    i = close + 1
                } else {
                    if (!replacement[i].isDigit()) throw IllegalArgumentException("Illegal group reference")
                    var number = replacement[i++] - '0'
                    if (number > groupCount) throw IndexOutOfBoundsException("No group $number")
                    while (i < replacement.length && replacement[i].isDigit()) {
                        val more = number * 10 + (replacement[i] - '0')
                        if (more > groupCount) break
                        number = more
                        i++
                    }
                    groupByIndex(number)?.let(out::append)
                }
            }
            else -> out.append(c)
        }
    }
}
