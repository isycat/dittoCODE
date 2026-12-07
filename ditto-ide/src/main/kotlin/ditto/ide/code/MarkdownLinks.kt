package ditto.ide.code

/** The link or image address under a column of a line of Markdown, for Ctrl+click in the source view. */
object MarkdownLinks {
    /** `[text](address)` and `![alt](address)`, the address bare or in angle brackets, with an optional title. */
    private val inline = Regex("""!?\[[^\]]*]\(\s*(?:<([^>]*)>|([^)\s]*))(?:\s+(?:"[^"]*"|'[^']*'))?\s*\)""")

    /** `<https://...>` and a bare web address. */
    private val automatic = Regex("""<((?:https?|mailto):[^>\s]+)>|\bhttps?://[^\s<>)\]]+""")

    /** The address of the link [column] of [line] is in, or null where it is in none. */
    fun destinationAt(line: String, column: Int): String? {
        for (match in inline.findAll(line)) {
            if (column in match.range.first..match.range.last + 1) return match.groupValues[1].ifEmpty { match.groupValues[2] }.ifEmpty { null }
        }
        for (match in automatic.findAll(line)) {
            if (column in match.range.first..match.range.last + 1) return match.groupValues[1].ifEmpty { match.value.trimEnd('.', ',', ';', ':', '!', '?') }
        }
        return null
    }
}
