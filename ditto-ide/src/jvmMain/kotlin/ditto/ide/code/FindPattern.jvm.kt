package ditto.ide.code

import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

internal actual class FindPattern(private val pattern: Pattern) {
    actual fun matcher(text: CharSequence): FindMatcher = FindMatcher(pattern.matcher(text))
}

internal actual fun findPattern(source: String, ignoreCase: Boolean): FindPattern {
    val flags = Pattern.MULTILINE or (if (ignoreCase) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0)
    return try {
        FindPattern(Pattern.compile(source, flags))
    } catch (failure: PatternSyntaxException) {
        throw FindSyntaxException(failure.description)
    }
}

internal actual class FindMatcher(private val matcher: Matcher) {
    actual fun region(from: Int, to: Int): FindMatcher = apply { matcher.region(from, to).useTransparentBounds(true).useAnchoringBounds(false) }
    actual fun reset(text: CharSequence): FindMatcher = apply { matcher.reset(text) }
    actual fun find(): Boolean = matcher.find()
    actual fun lookingAt(): Boolean = matcher.lookingAt()
    actual fun start(): Int = matcher.start()
    actual fun end(): Int = matcher.end()
    actual fun appendReplacement(out: StringBuilder, replacement: String) {
        matcher.appendReplacement(out, replacement)
    }
    actual fun appendTail(out: StringBuilder): StringBuilder = matcher.appendTail(out)
}
