package ditto.ide.markdown

import ditto.ide.code.ClipboardImage
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** What pasting a link, image address, or clipboard image does in a Markdown editor, as VS Code, Typora and Obsidian do. */
object MarkdownPaste {
    private val URL = Regex("""^(https?|ftp)://\S+$|^mailto:\S+$""", RegexOption.IGNORE_CASE)
    private val DATA_IMAGE = Regex("""^data:image/[a-zA-Z0-9.+-]+;base64,[A-Za-z0-9+/=]+$""", RegexOption.IGNORE_CASE)
    private val IMAGE = Regex("""\.(png|jpe?g|gif|webp|bmp|svg|avif)([?#]\S*)?$""", RegexOption.IGNORE_CASE)
    private val PATH = Regex("""^([A-Za-z]:[\\/]|/|\\\\).+""")

    /**
     * The text to write for [pasted] over [selected] (empty for nothing selected), or null to paste it as it is: a URL over
     * selected text on one line makes `[text](url)`; an image's URL, data URI, or file path over nothing makes `![](url)`.
     */
    fun link(selected: String, pasted: String): String? {
        val text = pasted.trim()
        if (text.isEmpty() || text.contains('\n')) return null
        if (DATA_IMAGE.matches(text)) {
            val alt = altText(selected)
            return "![$alt]($text)"
        }
        val url = when {
            URL.matches(text) -> text
            PATH.matches(text) && IMAGE.containsMatchIn(text) -> text.replace('\\', '/').let { if (it.contains(' ')) "<$it>" else it }
            else -> return null
        }
        if (selected.isEmpty()) return if (IMAGE.containsMatchIn(text)) "![]($url)" else null
        if (selected.contains('\n') || selected.isBlank() || URL.matches(selected.trim())) return null
        return "[$selected]($url)"
    }

    /** Encodes [image] as an inline base64 Markdown image (`![alt](data:image/...;base64,...)`). */
    @OptIn(ExperimentalEncodingApi::class)
    fun image(selected: String, image: ClipboardImage): String {
        val alt = altText(selected)
        val encoded = Base64.encode(image.bytes)
        return "![$alt](data:${image.mimeType};base64,$encoded)"
    }

    private fun altText(selected: String): String {
        val trimmed = selected.trim()
        if (trimmed.isEmpty() || '\n' in trimmed || '[' in trimmed || ']' in trimmed) return ""
        return trimmed
    }
}
