package ditto.ide.markdown

import ditto.ide.Disk
import ditto.ide.code.ClipboardImage
import kotlin.io.encoding.Base64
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
    fun image(selected: String, image: ClipboardImage, beside: FilePath?): String {
        val alt = altText(selected)
        beside?.let { document -> besides(image.mimeType, image.bytes, document) }?.let { return link(alt, it) }
        return inFile(alt, image.mimeType, image.bytes)
    }

    /** A picture written into the text itself. */
    fun inFile(alt: String, mimeType: String, bytes: ByteArray): String = "![$alt](data:$mimeType;base64,${Base64.encode(bytes)})"

    /** A picture that is [file], beside its document. */
    fun link(alt: String, file: FilePath): String = "![$alt](${address(file.name)})"

    /** The file beside [document], named after it, that holds the picture of [bytes]: one of the names
     * [instead], written over, one that holds it already, or a new one; null where none can be written. */
    fun besides(mimeType: String, bytes: ByteArray, document: FilePath, instead: List<String> = emptyList()): FilePath? = runCatching {
        val directory = document.parent ?: return null
        val name = document.name.substringBeforeLast('.')
        val type = mimeType.substringAfter('/').substringBefore('+').lowercase().let { if (it == "jpeg") "jpg" else it }
        instead.firstOrNull { it.endsWith(".$type") && it.startsWith("$name-") && '/' !in it && '\\' !in it }?.let { mine ->
            val file = directory.resolve(mine)
            if (!Disk.bytes(file).contentEquals(bytes)) {
                Disk.writeWhole(file) { out -> out(bytes) }
                Pictures.rewritten(file)
            }
            return file
        }
        for (number in 1..Int.MAX_VALUE) {
            val file = directory.resolve("$name-$number.$type")
            if (!Disk.exists(file)) {
                Disk.writeWhole(file) { out -> out(bytes) }
                return file
            }
            if (Disk.size(file) == bytes.size.toLong() && Disk.bytes(file).contentEquals(bytes)) return file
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
