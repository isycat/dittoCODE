package ditto.ide.markdown

/** What pasting a link or an image's address does in a Markdown editor, as VS Code, Typora and Obsidian do. */
object MarkdownPaste {
    private val URL = Regex("""^(https?|ftp)://\S+$|^mailto:\S+$""", RegexOption.IGNORE_CASE)
    private val IMAGE = Regex("""\.(png|jpe?g|gif|webp|bmp|svg|avif)([?#]\S*)?$""", RegexOption.IGNORE_CASE)
    private val PATH = Regex("""^([A-Za-z]:[\\/]|/|\\\\).+""")

    /**
     * The text to write for [pasted] over [selected] (empty for nothing selected), or null to paste it as it is: a URL over
     * selected text on one line makes `[text](url)`; an image's URL or file path over nothing makes `![](url)`.
     */
    fun link(selected: String, pasted: String): String? {
        val text = pasted.trim()
        if (text.isEmpty() || text.contains('\n')) return null
        val url = when {
            URL.matches(text) -> text
            PATH.matches(text) && IMAGE.containsMatchIn(text) -> text.replace('\\', '/').let { if (it.contains(' ')) "<$it>" else it }
            else -> return null
        }
        if (selected.isEmpty()) return if (IMAGE.containsMatchIn(text)) "![]($url)" else null
        if (selected.contains('\n') || selected.isBlank() || URL.matches(selected.trim())) return null
        return "[$selected]($url)"
    }
}
