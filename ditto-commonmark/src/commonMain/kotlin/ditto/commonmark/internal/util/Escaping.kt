// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.internal.util

object Escaping {
    const val ESCAPABLE: String = "[!\"#$%&'()*+,./:;<=>?@\\[\\\\\\]^_`{|}~-]"
    const val ENTITY: String = "&(?:#x[a-f0-9]{1,6}|#[0-9]{1,7}|[a-z][a-z0-9]{1,31});"

    private val BACKSLASH_OR_AMP = Regex("[\\\\&]")
    private val ENTITY_OR_ESCAPED_CHAR = Regex("\\\\" + ESCAPABLE + '|' + ENTITY, RegexOption.IGNORE_CASE)
    private val ESCAPE_IN_URI = Regex("(%[a-fA-F0-9]{0,2}|[^:/?#@!$&'()*+,;=a-zA-Z0-9\\-._~])")
    private val HEX_DIGITS = "0123456789ABCDEF"
    private val WHITESPACE = Regex("[ \t\r\n]+")

    private val UNESCAPE_REPLACER: (String, StringBuilder) -> Unit = { input, sb ->
        if (input[0] == '\\') sb.append(input, 1, input.length) else sb.append(Html5Entities.entityToString(input))
    }

    private val URI_REPLACER: (String, StringBuilder) -> Unit = { input, sb ->
        if (input.startsWith("%")) {
            if (input.length == 3) {
                sb.append(input)
            } else {
                sb.append("%25")
                sb.append(input, 1, input.length)
            }
        } else {
            for (b in input.encodeToByteArray()) {
                val v = b.toInt()
                sb.append('%')
                sb.append(HEX_DIGITS[(v shr 4) and 0xF])
                sb.append(HEX_DIGITS[v and 0xF])
            }
        }
    }

    fun escapeHtml(input: String): String {
        var sb: StringBuilder? = null
        for (i in input.indices) {
            val c = input[i]
            val replacement = when (c) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> "&quot;"
                else -> {
                    sb?.append(c)
                    continue
                }
            }
            if (sb == null) {
                sb = StringBuilder()
                sb.append(input, 0, i)
            }
            sb.append(replacement)
        }
        return sb?.toString() ?: input
    }

    /** Replaces entities and backslash escapes with what they stand for. */
    fun unescapeString(s: String): String =
        if (BACKSLASH_OR_AMP.containsMatchIn(s)) replaceAll(ENTITY_OR_ESCAPED_CHAR, s, UNESCAPE_REPLACER) else s

    fun percentEncodeUrl(s: String): String = replaceAll(ESCAPE_IN_URI, s, URI_REPLACER)

    /** A link label as CommonMark matches labels: trimmed, case folded, each run of white space one space. */
    fun normalizeLabelContent(input: String): String {
        val trimmed = Parsing.trim(input)
        val caseFolded = trimmed.lowercase().uppercase()
        return WHITESPACE.replace(caseFolded, " ")
    }


    private fun replaceAll(p: Regex, s: String, replacer: (String, StringBuilder) -> Unit): String {
        var match = p.find(s) ?: return s
        val sb = StringBuilder(s.length + 16)
        var lastEnd = 0
        while (true) {
            sb.append(s, lastEnd, match.range.first)
            replacer(match.value, sb)
            lastEnd = match.range.last + 1
            match = match.next() ?: break
        }
        if (lastEnd != s.length) sb.append(s, lastEnd, s.length)
        return sb.toString()
    }
}
