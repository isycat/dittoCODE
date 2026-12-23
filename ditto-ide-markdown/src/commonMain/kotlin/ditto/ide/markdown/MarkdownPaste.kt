package ditto.ide.markdown

import ditto.ide.Disk
import ditto.ide.code.ClipboardImage
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import toolkit.files.FilePath

/** What pasting a link, image address, or clipboard image does in a Markdown editor, as VS Code, Typora and Obsidian do. */
object MarkdownPaste {
    private val URL = Regex("""^(https?|ftp)://\S+$|^mailto:\S+$""", RegexOption.IGNORE_CASE)
    private val IMAGE = Regex("""\.(png|jpe?g|gif|webp|bmp|svg|avif)([?#]\S*)?$""", RegexOption.IGNORE_CASE)
    private val PATH = Regex("""^([A-Za-z]:[\\/]|/|\\\\).+""")

    /**
     * The text to write for [pasted] over [selected] (empty for nothing selected), or null to paste it as it is: a URL over
     * selected text on one line makes `[text](url)`; an image's URL, data URI, or file path over nothing makes `![](url)`.
     */
    fun link(selected: String, pasted: String): String? {
        val text = pasted.trim()
        if (text.isEmpty() || text.contains('\n')) return null
        if (isPicture(text) && text.none { it.isWhitespace() || it == '(' || it == ')' }) {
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

    /**
     * Whether [address] is a picture itself, in base64 (`data:image/png;base64,...`), told by how it begins: it may be
     * millions of characters long, and is asked each time its line is drawn.
     */
    fun isPicture(address: String): Boolean {
        if (!address.startsWith(DATA, ignoreCase = true)) return false
        val end = address.indexOf(';', DATA.length)
        return end > DATA.length && address.startsWith(BASE64, end, ignoreCase = true) && address.length > end + BASE64.length
    }

    private const val DATA = "data:image/"
    private const val BASE64 = ";base64,"

    /**
     * [image] as Markdown names one: inline in base64 (`![alt](data:image/...;base64,...)`), or, for one to be kept
     * [beside] the document's file, by the name of the file it was written to there. Inline too where that can't be written.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun image(selected: String, image: ClipboardImage, beside: FilePath?): String {
        val alt = altText(selected)
        beside?.let { document -> written(image, document) }?.let { return "![$alt](${address(it.name)})" }
        val encoded = Base64.encode(image.bytes)
        return "![$alt](data:${image.mimeType};base64,$encoded)"
    }

    /** The file beside [document], named after it, that holds [image]: one that holds it already, or a new one; null where none can be written. */
    private fun written(image: ClipboardImage, document: FilePath): FilePath? = runCatching {
        val directory = document.parent ?: return null
        val name = document.name.substringBeforeLast('.')
        val type = image.mimeType.substringAfter('/').substringBefore('+').lowercase().let { if (it == "jpeg") "jpg" else it }
        for (number in 1..Int.MAX_VALUE) {
            val file = directory.resolve("$name-$number.$type")
            if (!Disk.exists(file)) {
                Disk.writeWhole(file) { out -> out(image.bytes) }
                return file
            }
            if (Disk.size(file) == image.bytes.size.toLong() && Disk.bytes(file).contentEquals(image.bytes)) return file
        }
        null
    }.getOrNull()

    /** A file's [name] as a link's address: what would end or change it there escaped. */
    private fun address(name: String): String = buildString {
        for (c in name) if (c in " ()<>%#?\\\"") append('%').append(c.code.toString(16).uppercase()) else append(c)
    }

    private fun altText(selected: String): String {
        val trimmed = selected.trim()
        if (trimmed.isEmpty() || '\n' in trimmed || '[' in trimmed || ']' in trimmed) return ""
        return trimmed
    }
}
