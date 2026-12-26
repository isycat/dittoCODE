package ditto.ide

/**
 * What a language says of what is at a place, as resting the pointer on it or Inspect shows it; each part null where it
 * has nothing to say.
 */
data class Inspection(
    /** Its type, written or inferred: of a value, an expression or a call's result. */
    val type: String? = null,
    /** The declaration it stands for, as code, without its body. */
    val declaration: String? = null,
    /** Where that is declared: its package and file. */
    val place: String? = null,
    /** What the declaration's own documentation says. */
    val documentation: String? = null,
) {
    val empty: Boolean get() = type.isNullOrBlank() && declaration.isNullOrBlank() && place.isNullOrBlank() && documentation.isNullOrBlank()

    companion object {
        /**
         * A language server's hover, written in Markdown: the code it opens with is the declaration, one before it
         * (rust-analyzer's path, `game::shapes`) where that is; what follows documents it.
         */
        fun ofMarkdown(markdown: String): Inspection? {
            val blocks = ArrayList<String>()
            val lines = markdown.lines()
            var at = 0
            while (true) {
                while (at < lines.size && (lines[at].isBlank() || lines[at].trim() == RULE)) at++
                val fence = lines.getOrNull(at)?.trim()?.takeIf { it.startsWith(FENCE) } ?: break
                val marks = fence.takeWhile { it == '`' }
                val end = (at + 1 until lines.size).firstOrNull { lines[it].trim() == marks } ?: lines.size
                lines.subList(at + 1, end).joinToString("\n").trim('\n').takeIf { it.isNotBlank() }?.let { blocks += it }
                at = minOf(end + 1, lines.size)
            }
            val rest = ditto.ide.lsp.plainText(lines.drop(at).joinToString("\n"))
            // One line before the declaration says where it is; any other code before it belongs to it.
            val placed = blocks.size > 1 && '\n' !in blocks.first()
            return Inspection(
                declaration = blocks.drop(if (placed) 1 else 0).joinToString("\n").ifBlank { null },
                place = blocks.firstOrNull()?.takeIf { placed },
                documentation = rest.ifBlank { null },
            ).takeUnless { it.empty }
        }

        private const val FENCE = "```"
        private const val RULE = "---"
    }
}
