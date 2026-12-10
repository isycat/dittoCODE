package ditto.ide.code

/** A search pattern that does not read; [description] says what is wrong with it. */
class FindSyntaxException(val description: String) : IllegalArgumentException(description)

/**
 * A compiled search pattern, read as Java's regular expressions read it on the JVM, where the code editor was made, and
 * as Kotlin's engine reads the same syntax natively.
 */
internal expect class FindPattern {
    /** A matcher over [text], its region the whole text. */
    fun matcher(text: CharSequence): FindMatcher
}

/** [source] compiled, case-insensitive (Unicode case folding) where [ignoreCase], `^` and `$` at every line; throws [FindSyntaxException] where it does not read. */
internal expect fun findPattern(source: String, ignoreCase: Boolean): FindPattern

/** Matches of a [FindPattern] in a text, found one after another as Java's `Matcher` finds them. */
internal expect class FindMatcher {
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
