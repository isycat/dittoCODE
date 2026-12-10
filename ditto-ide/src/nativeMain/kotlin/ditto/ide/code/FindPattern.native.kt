package ditto.ide.code

internal actual class FindPattern(val regex: Regex) {
    actual fun matcher(text: CharSequence): FindMatcher = FindMatcher(regex, text)
}

internal actual fun findPattern(source: String, ignoreCase: Boolean): FindPattern {
    val options = if (ignoreCase) setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE) else setOf(RegexOption.MULTILINE)
    return try {
        FindPattern(Regex(source, options))
    } catch (failure: IllegalArgumentException) {
        throw FindSyntaxException(failure.message ?: "the pattern does not read")
    }
}

// The engine has no region with transparent bounds: the text is searched whole from the region's start, and a match that
// would run past the region's end is not one (the text beyond is seen by what looks ahead, as Java's transparent bounds).
internal actual class FindMatcher(private val regex: Regex, private var text: CharSequence) {
    private var from = 0
    private var to = text.length
    private var next = 0
    private var current: MatchResult? = null
    private var appended = 0

    actual fun region(from: Int, to: Int): FindMatcher = apply {
        this.from = from
        this.to = to
        restart()
    }

    actual fun reset(text: CharSequence): FindMatcher = apply {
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

    actual fun find(): Boolean {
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

    actual fun lookingAt(): Boolean {
        val found = regex.matchAt(text, from)?.takeIf { it.range.last + 1 <= to }
        current = found
        if (found != null) next = if (found.range.isEmpty()) found.range.first + 1 else found.range.last + 1
        return found != null
    }

    actual fun start(): Int = (current ?: error("no match")).range.first

    actual fun end(): Int = (current ?: error("no match")).range.last + 1

    actual fun appendReplacement(out: StringBuilder, replacement: String) {
        val match = current ?: error("no match")
        out.append(text, appended, match.range.first)
        expandReplacement(out, match, replacement)
        appended = match.range.last + 1
    }

    actual fun appendTail(out: StringBuilder): StringBuilder = out.append(text, appended, text.length)
}

// A replacement as Java's Matcher reads it: `$n` the group n (as many digits as name a group), `${name}` a named group,
// `\` takes the next character as it is.
private fun expandReplacement(out: StringBuilder, match: MatchResult, replacement: String) {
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
                    val group = (match.groups as? MatchNamedGroupCollection)?.get(name) ?: throw IllegalArgumentException("No group with name {$name}")
                    out.append(group.value)
                    i = close + 1
                } else {
                    if (!replacement[i].isDigit()) throw IllegalArgumentException("Illegal group reference")
                    var number = replacement[i++] - '0'
                    if (number >= match.groups.size) throw IndexOutOfBoundsException("No group $number")
                    while (i < replacement.length && replacement[i].isDigit()) {
                        val more = number * 10 + (replacement[i] - '0')
                        if (more >= match.groups.size) break
                        number = more
                        i++
                    }
                    match.groups[number]?.let { out.append(it.value) }
                }
            }
            else -> out.append(c)
        }
    }
}
