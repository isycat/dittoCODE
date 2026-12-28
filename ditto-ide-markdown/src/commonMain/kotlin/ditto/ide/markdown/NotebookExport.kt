package ditto.ide.markdown

import com.isycat.compose.ditto.Tone
import ditto.commonmark.ext.footnotes.FootnoteDefinition
import ditto.commonmark.ext.footnotes.FootnoteReference
import ditto.commonmark.ext.gfm.strikethrough.Strikethrough
import ditto.commonmark.ext.gfm.tables.TableBlock
import ditto.commonmark.ext.gfm.tables.TableBody
import ditto.commonmark.ext.gfm.tables.TableCell
import ditto.commonmark.ext.gfm.tables.TableHead
import ditto.commonmark.ext.gfm.tables.TableRow
import ditto.commonmark.ext.task.list.items.TaskListItemMarker
import ditto.commonmark.node.BlockQuote
import ditto.commonmark.node.BulletList
import ditto.commonmark.node.Code
import ditto.commonmark.node.Emphasis
import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.HardLineBreak
import ditto.commonmark.node.Heading
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.HtmlInline
import ditto.commonmark.node.Image
import ditto.commonmark.node.IndentedCodeBlock
import ditto.commonmark.node.Link
import ditto.commonmark.node.LinkReferenceDefinition
import ditto.commonmark.node.ListItem
import ditto.commonmark.node.Node
import ditto.commonmark.node.OrderedList
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.SoftLineBreak
import ditto.commonmark.node.StrongEmphasis
import ditto.commonmark.node.Text
import ditto.commonmark.node.ThematicBreak
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.Disk
import ditto.ide.DiskFailure
import ditto.ide.ioDispatcher
import ditto.ide.tell
import kotlin.io.encoding.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.text.loc

/**
 * Exports a Markdown notebook to standalone HTML, clean Markdown (with saved outputs stripped), or a runnable script
 * joining the blocks of one language (IDE-163). Pure common code: works on Windows, Linux, macOS and the browser.
 */
object NotebookExport {
    sealed class Kind {
        data object Html : Kind()
        data object CleanMarkdown : Kind()
        data class Script(val language: String) : Kind()
    }

    /** File extension for a script exported from fenced blocks named [word]. */
    fun extensionOf(word: String): String = when (word.lowercase()) {
        "kotl" -> "kotl"
        "python", "py" -> "py"
        else -> languageOf(word)?.extensions?.firstOrNull() ?: word.lowercase()
    }

    /** [text] with every `<!-- output --> ... <!-- /output -->` region removed cleanly. */
    fun stripOutputs(text: String): String {
        val document = Markdown.parse(text)
        val ranges = ArrayList<IntRange>()
        var openStart: Int? = null
        fun visit(node: Node) {
            if (node is HtmlBlock) {
                val trimmed = node.literal.trim()
                if (trimmed == "<!-- output -->" && openStart == null) {
                    openStart = startOf(node)
                    return
                }
                if (trimmed == "<!-- /output -->" && openStart != null) {
                    val end = endOf(node)
                    if (end != null) ranges += openStart!!..end
                    openStart = null
                    return
                }
            }
            var child = node.firstChild
            while (child != null) {
                visit(child)
                child = child.next
            }
        }
        visit(document)
        if (ranges.isEmpty()) return text
        val out = StringBuilder(text.length)
        var cursor = 0
        for (range in ranges) {
            var from = range.first
            var to = range.last
            // Consume leading blank lines before the output marker, leaving a single break if content follows.
            while (from > cursor && text[from - 1] == '\n') from--
            while (to < text.length && text[to] == '\n') to++
            out.append(text, cursor, from)
            if (from > 0 && to < text.length) out.append("\n\n")
            else if (from > 0) out.append('\n')
            cursor = to
        }
        out.append(text, cursor, text.length)
        return out.toString()
    }

    /** Every runnable block of [language] in [text] joined as a standalone script, ignoring output blocks. */
    fun script(text: String, language: String): String {
        val parts = Notebook.fences(text).filter { it.word.equals(language, ignoreCase = true) }.map { it.code.trimEnd('\n') }
        if (parts.isEmpty()) return ""
        return parts.joinToString("\n\n") + "\n"
    }

    /**
     * Standalone HTML5 document for [text] with embedded GitHub-style light/dark CSS and all outputs rendered seamlessly
     * (output marker comments omitted). Local relative pictures are inlined as data URIs when [base] is given.
     */
    fun html(text: String, title: String = "Notebook", base: FilePath? = null): String {
        val document = Markdown.parse(text)
        val blocks = topBlocks(document)
        val body = StringBuilder()
        val renderer = HtmlRenderer(body, base)
        for (block in blocks) renderer.block(block)
        return buildString {
            append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
            append("<title>").append(escapeHtml(title)).append("</title>\n")
            append("<style>\n").append(CSS).append("\n</style>\n</head>\n<body>\n<main class=\"notebook\">\n")
            append(body)
            append("</main>\n</body>\n</html>\n")
        }
    }

    /** Sibling file path beside [document]'s file for [kind], or null when [document] is untitled or has no parent directory. */
    fun targetFile(document: CodeDocument, kind: Kind): FilePath? {
        if (document.untitled) return null
        val parent = document.file.parent ?: return null
        val stem = document.file.name.substringBeforeLast('.').ifEmpty { "notebook" }
        val fileName = when (kind) {
            Kind.Html -> "$stem.html"
            Kind.CleanMarkdown -> "$stem-clean.md"
            is Kind.Script -> "$stem.${extensionOf(kind.language)}"
        }
        return parent.resolve(fileName)
    }

    /** Generates the exported text for [kind] from [text] and optional [title]/[base]. */
    fun render(text: String, kind: Kind, title: String = "Notebook", base: FilePath? = null): String = when (kind) {
        Kind.Html -> html(text, title, base)
        Kind.CleanMarkdown -> stripOutputs(text)
        is Kind.Script -> script(text, kind.language)
    }

    /**
     * Exports [document] in [kind]: writes atomically beside [document]'s file when saved on disk, or copies to the
     * clipboard when untitled, and reports the result through [documents].
     */
    suspend fun export(document: CodeDocument, documents: CodeDocuments, kind: Kind): FilePath? {
        val text = document.editor.text
        val title = document.file.name.substringBeforeLast('.').ifEmpty { document.file.name }
        val base = document.file.parent
        val exported = withContext(Dispatchers.Default) { render(text, kind, title, base) }
        val target = targetFile(document, kind)
        if (target == null) {
            document.editor.clipboard.text = exported
            val label = when (kind) {
                Kind.Html -> "HTML"
                Kind.CleanMarkdown -> "clean Markdown"
                is Kind.Script -> "${kind.language} script"
            }
            documents.tell("Copied exported $label to clipboard".loc, Tone.Good, document)
            return null
        }
        return try {
            withContext(ioDispatcher) { Disk.writeWhole(target) { out -> out(exported.encodeToByteArray()) } }
            documents.tell("Exported {file}".loc("file" to target.name), Tone.Good, document)
            target
        } catch (failure: DiskFailure) {
            documents.tell("Could not export {file}: {why}".loc("file" to target.name, "why" to (failure.message ?: "")), Tone.Failed, document, failure)
            null
        }
    }

    private class HtmlRenderer(private val out: StringBuilder, private val base: FilePath?) {
        fun block(node: Node) {
            if (NotebookOutput.isMarker(node)) return
            when (node) {
                is Heading -> {
                    out.append("<h").append(node.level).append(">")
                    childrenInline(node)
                    out.append("</h").append(node.level).append(">\n")
                }
                is Paragraph -> {
                    out.append("<p>")
                    childrenInline(node)
                    out.append("</p>\n")
                }
                is FencedCodeBlock -> {
                    val lang = node.info.trim().substringBefore(' ')
                    out.append("<pre><code")
                    if (lang.isNotEmpty()) out.append(" class=\"language-").append(escapeAttr(lang)).append("\"")
                    out.append(">").append(escapeHtml(node.literal)).append("</code></pre>\n")
                }
                is IndentedCodeBlock -> {
                    out.append("<pre><code>").append(escapeHtml(node.literal)).append("</code></pre>\n")
                }
                is BlockQuote -> {
                    val alert = node.firstChild as? AlertTitle
                    if (alert != null) {
                        val kind = alert.kind.name.lowercase()
                        out.append("<div class=\"alert alert-").append(kind).append("\">\n")
                        out.append("<p class=\"alert-title\">").append(escapeHtml(alert.kind.title)).append("</p>\n")
                        var child = alert.next
                        while (child != null) {
                            block(child)
                            child = child.next
                        }
                        out.append("</div>\n")
                    } else {
                        out.append("<blockquote>\n")
                        childrenBlocks(node)
                        out.append("</blockquote>\n")
                    }
                }
                is BulletList -> {
                    out.append("<ul>\n")
                    childrenBlocks(node)
                    out.append("</ul>\n")
                }
                is OrderedList -> {
                    out.append("<ol")
                    val start = node.markerStartNumber
                    if (start != null && start != 1) out.append(" start=\"").append(start).append("\"")
                    out.append(">\n")
                    childrenBlocks(node)
                    out.append("</ol>\n")
                }
                is ListItem -> {
                    val task = node.firstChild as? TaskListItemMarker
                    out.append(if (task != null) "<li class=\"task\">" else "<li>")
                    if (task != null) {
                        out.append("<input type=\"checkbox\" disabled")
                        if (task.isChecked) out.append(" checked")
                        out.append("> ")
                    }
                    var child = if (task != null) task.next else node.firstChild
                    while (child != null) {
                        if (child is Paragraph && task != null && child.previous === task && child.next == null) {
                            childrenInline(child)
                        } else {
                            block(child)
                        }
                        child = child.next
                    }
                    out.append("</li>\n")
                }
                is TableBlock -> {
                    out.append("<table>\n")
                    var part = node.firstChild
                    while (part != null) {
                        when (part) {
                            is TableHead -> {
                                out.append("<thead>\n")
                                tableRows(part, header = true)
                                out.append("</thead>\n")
                            }
                            is TableBody -> {
                                out.append("<tbody>\n")
                                tableRows(part, header = false)
                                out.append("</tbody>\n")
                            }
                        }
                        part = part.next
                    }
                    out.append("</table>\n")
                }
                is ThematicBreak -> out.append("<hr>\n")
                is HtmlBlock -> {
                    if (HtmlTables.shows(node.literal)) out.append(node.literal).append('\n')
                }
                is Footnotes -> {
                    out.append("<section class=\"footnotes\"><hr><ol>\n")
                    for (definition in node.definitions) {
                        out.append("<li id=\"fn-").append(escapeAttr(definition.label)).append("\">")
                        childrenBlocks(definition)
                        out.append("</li>\n")
                    }
                    out.append("</ol></section>\n")
                }
                is LinkReferenceDefinition -> Unit
                else -> childrenBlocks(node)
            }
        }

        private fun tableRows(container: Node, header: Boolean) {
            var row = container.firstChild
            while (row != null) {
                if (row is TableRow) {
                    out.append("<tr>")
                    var cell = row.firstChild
                    while (cell != null) {
                        if (cell is TableCell) {
                            val tag = if (header || cell.isHeader) "th" else "td"
                            val align = when (cell.alignment) {
                                TableCell.Alignment.LEFT -> " style=\"text-align:left\""
                                TableCell.Alignment.CENTER -> " style=\"text-align:center\""
                                TableCell.Alignment.RIGHT -> " style=\"text-align:right\""
                                null -> ""
                            }
                            out.append("<").append(tag).append(align).append(">")
                            childrenInline(cell)
                            out.append("</").append(tag).append(">")
                        }
                        cell = cell.next
                    }
                    out.append("</tr>\n")
                }
                row = row.next
            }
        }

        private fun childrenBlocks(parent: Node) {
            var child = parent.firstChild
            while (child != null) {
                block(child)
                child = child.next
            }
        }

        private fun childrenInline(parent: Node) {
            var child = parent.firstChild
            while (child != null) {
                inline(child)
                child = child.next
            }
        }

        private fun inline(node: Node) {
            when (node) {
                is Text -> out.append(escapeHtml(node.literal))
                is Code -> out.append("<code>").append(escapeHtml(node.literal)).append("</code>")
                is Emphasis -> {
                    out.append("<em>")
                    childrenInline(node)
                    out.append("</em>")
                }
                is StrongEmphasis -> {
                    out.append("<strong>")
                    childrenInline(node)
                    out.append("</strong>")
                }
                is Strikethrough -> {
                    out.append("<del>")
                    childrenInline(node)
                    out.append("</del>")
                }
                is Link -> {
                    out.append("<a href=\"").append(escapeAttr(node.destination)).append("\"")
                    node.title?.takeIf { it.isNotEmpty() }?.let { out.append(" title=\"").append(escapeAttr(it)).append("\"") }
                    out.append(">")
                    childrenInline(node)
                    out.append("</a>")
                }
                is Image -> {
                    val src = resolveImageSrc(node.destination)
                    out.append("<img src=\"").append(escapeAttr(src)).append("\" alt=\"").append(escapeAttr(plainText(node))).append("\"")
                    node.title?.takeIf { it.isNotEmpty() }?.let { out.append(" title=\"").append(escapeAttr(it)).append("\"") }
                    out.append(">")
                }
                is SoftLineBreak -> out.append('\n')
                is HardLineBreak -> out.append("<br>\n")
                is HtmlInline -> out.append(node.literal)
                is FootnoteReference -> {
                    out.append("<sup><a href=\"#fn-").append(escapeAttr(node.label)).append("\">")
                        .append(escapeHtml(node.label)).append("</a></sup>")
                }
                else -> childrenInline(node)
            }
        }

        private fun resolveImageSrc(destination: String): String {
            if (destination.startsWith("data:", ignoreCase = true) ||
                destination.startsWith("http://", ignoreCase = true) ||
                destination.startsWith("https://", ignoreCase = true)
            ) return destination
            val dir = base ?: return destination
            val decoded = percentDecoded(destination) ?: destination
            val file = dir.resolve(decoded)
            val bytes = Disk.bytes(file) ?: return destination
            val mime = when (decoded.substringAfterLast('.', "").lowercase()) {
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "svg" -> "image/svg+xml"
                "bmp" -> "image/bmp"
                else -> "application/octet-stream"
            }
            return "data:$mime;base64,${Base64.encode(bytes)}"
        }

        private fun plainText(node: Node): String = buildString {
            fun walk(n: Node) {
                when (n) {
                    is Text -> append(n.literal)
                    is Code -> append(n.literal)
                    else -> {
                        var child = n.firstChild
                        while (child != null) {
                            walk(child)
                            child = child.next
                        }
                    }
                }
            }
            walk(node)
        }
    }

    private fun escapeHtml(text: String): String = buildString(text.length) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            else -> append(c)
        }
    }

    private fun escapeAttr(text: String): String = buildString(text.length) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            else -> append(c)
        }
    }

    private val CSS = """
        :root { color-scheme: light dark; --bg: #ffffff; --fg: #1f2328; --muted: #656d76; --code-bg: #f6f8fa; --border: #d0d7de; --link: #6b4ce6; --note: #0969da; --tip: #1a7f37; --important: #8250df; --warning: #9a6700; --caution: #cf222e; }
        @media (prefers-color-scheme: dark) { :root { --bg: #0f0f15; --fg: #e6e7ee; --muted: #9aa0ae; --code-bg: #181822; --border: #2c2d3c; --link: #b4a7ff; --note: #58a6ff; --tip: #3fb950; --important: #b4a7ff; --warning: #d29922; --caution: #f85149; } }
        * { box-sizing: border-box; }
        body { margin: 0; background: var(--bg); color: var(--fg); font: 16px/1.5 -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; }
        .notebook { max-width: 900px; margin: 0 auto; padding: 32px; }
        h1, h2 { border-bottom: 1px solid var(--border); padding-bottom: 0.3em; }
        h1, h2, h3, h4, h5, h6 { margin: 24px 0 16px; font-weight: 600; line-height: 1.25; }
        p, pre, blockquote, table, ul, ol, .alert { margin: 0 0 16px; }
        a { color: var(--link); }
        code { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 85%; background: var(--code-bg); padding: 0.2em 0.4em; border-radius: 6px; }
        pre { background: var(--code-bg); padding: 16px; border-radius: 6px; overflow-x: auto; line-height: 1.45; }
        pre code { background: none; padding: 0; font-size: 85%; }
        blockquote { padding: 0 1em; color: var(--muted); border-left: 0.25em solid var(--border); }
        .alert { padding: 8px 16px; border-left: 0.25em solid var(--border); }
        .alert-title { font-weight: 600; margin-bottom: 8px; }
        .alert-note { border-color: var(--note); } .alert-note .alert-title { color: var(--note); }
        .alert-tip { border-color: var(--tip); } .alert-tip .alert-title { color: var(--tip); }
        .alert-important { border-color: var(--important); } .alert-important .alert-title { color: var(--important); }
        .alert-warning { border-color: var(--warning); } .alert-warning .alert-title { color: var(--warning); }
        .alert-caution { border-color: var(--caution); } .alert-caution .alert-title { color: var(--caution); }
        table { border-collapse: collapse; width: max-content; max-width: 100%; display: block; overflow-x: auto; }
        th, td { border: 1px solid var(--border); padding: 6px 13px; }
        tr:nth-child(2n) { background: var(--code-bg); }
        img { max-width: 100%; height: auto; }
        hr { border: 0; height: 0.25em; background: var(--border); margin: 24px 0; }
        li.task { list-style: none; margin-left: -1.4em; }
    """.trimIndent()
}
