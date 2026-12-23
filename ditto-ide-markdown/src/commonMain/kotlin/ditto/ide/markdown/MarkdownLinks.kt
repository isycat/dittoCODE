package ditto.ide.markdown

import ditto.ide.code.SpellRegions

/** The link or image address under a column of a line of Markdown, for Ctrl+click in the source view. */
object MarkdownLinks {
    /** `[text](address)` and `![alt](address)`, the address bare or in angle brackets, with an optional title. */
    private val inline = Regex("""!?\[[^\]]*]\(\s*(?:<([^>]*)>|([^)\s]*))(?:\s+(?:"[^"]*"|'[^']*'))?\s*\)""")

    /** `<https://...>` and a bare web address. */
    private val automatic = Regex("""<((?:https?|mailto):[^>\s]+)>|\bhttps?://[^\s<>)\]]+""")

    /** The address of the link [column] of [line] is in, or null where it is in none. */
    fun destinationAt(line: String, column: Int): String? = at(line, column)?.second

    /** The columns of the link [column] of [line] is on, from its first to past its last, or null where it is on none. */
    fun rangeAt(line: String, column: Int): IntRange? = at(line, column)?.first

    private fun at(line: String, column: Int): Pair<IntRange, String>? {
        for (match in inline.findAll(SpellRegions.upToLast(line, ')'))) {
            if (column in match.range.first..match.range.last + 1) {
                val address = match.groupValues[1].ifEmpty { match.groupValues[2] }.ifEmpty { null } ?: return null
                return match.range.first until match.range.last + 1 to address
            }
        }
        for (match in automatic.findAll(line)) {
            if (column in match.range.first..match.range.last + 1) {
                val address = match.groupValues[1].ifEmpty { match.value.trimEnd('.', ',', ';', ':', '!', '?') }
                val end = if (match.groupValues[1].isEmpty()) match.range.first + address.length else match.range.last + 1
                return match.range.first until end to address
            }
        }
        return null
    }
}
