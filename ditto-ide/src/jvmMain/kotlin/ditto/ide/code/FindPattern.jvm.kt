package ditto.ide.code

import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

private class JavaFindPattern(private val pattern: Pattern) : FindPattern {
    override fun matcher(text: CharSequence): FindMatcher = JavaFindMatcher(pattern.matcher(text))
}

internal actual fun findPattern(source: String, ignoreCase: Boolean): FindPattern {
    val flags = Pattern.MULTILINE or (if (ignoreCase) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0)
    return try {
        JavaFindPattern(Pattern.compile(source, flags))
    } catch (failure: PatternSyntaxException) {
        throw FindSyntaxException(failure.description)
    }
}

private class JavaFindMatcher(private val matcher: Matcher) : FindMatcher {
    override fun region(from: Int, to: Int): FindMatcher = apply { matcher.region(from, to).useTransparentBounds(true).useAnchoringBounds(false) }
    override fun reset(text: CharSequence): FindMatcher = apply { matcher.reset(text) }
    override fun find(): Boolean = matcher.find()
    override fun lookingAt(): Boolean = matcher.lookingAt()
    override fun start(): Int = matcher.start()
    override fun end(): Int = matcher.end()
    override fun appendReplacement(out: StringBuilder, replacement: String) {
        matcher.appendReplacement(out, replacement)
    }
    override fun expandReplacement(replacement: String): String {
        val out = StringBuilder(replacement.length)
        expandReplacement(out, replacement, matcher.groupCount(), matcher::group, matcher::group)
        return out.toString()
    }
    override fun appendTail(out: StringBuilder): StringBuilder = matcher.appendTail(out)
}
