package ditto.ide.markdown

import ditto.commonmark.node.FencedCodeBlock
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.Node
import ditto.ide.BlockError
import ditto.ide.BlockPicture
import ditto.ide.BlockRun
import ditto.ide.BlockValue

/**
 * How what a block did is written in its document, right under it, as Org mode keeps results: Markdown between two
 * comments nothing shows, drawn as any Markdown is, so the next run knows what to replace. What was printed and a
 * value that is text are one code block, a table is a Markdown table, Markdown is itself, an error is a caution note as
 * GitHub writes them. Nothing else knows this form.
 */
internal object NotebookOutput {
    private const val OPEN = "<!-- output -->"
    private const val CLOSE = "<!-- /output -->"

    /** What is kept of a long output: its last lines, a table's first rows. */
    private const val LINES = 1_000
    private const val CHARACTERS = 100_000
    private const val ROWS = 100
    private const val CELL = 2_000

    /** Where the output kept under [fence] stands in the text, its comments with it: where it starts and where it ends, that not of it; null where there is none. */
    fun of(fence: FencedCodeBlock): IntRange? {
        val open = fence.next?.takeIf { marks(it, OPEN) } ?: return null
        var node = open.next
        while (node != null && !marks(node, CLOSE)) {
            if (marks(node, OPEN)) return null
            node = node.next
        }
        return (startOf(open) ?: return null)..(endOf(node) ?: return null)
    }

    /** Whether [node] is one of the comments round an output. */
    fun isMarker(node: Node): Boolean = marks(node, OPEN) || marks(node, CLOSE)

    private fun marks(node: Node, comment: String) = node is HtmlBlock && node.literal.trim() == comment

    private fun inFile(picture: BlockPicture) = MarkdownPaste.inFile("", picture.mimeType, picture.bytes)

    /** The lines that keep what [run] did, each picture as [picture] writes it; none where it did nothing there is to show. */
    fun write(run: BlockRun, picture: (BlockPicture) -> String = ::inFile): List<String> {
        val value = run.value
        val texts = listOfNotNull(
            run.output.trimEnd('\n').ifEmpty { null },
            (value as? BlockValue.Text)?.text?.ifEmpty { null },
        )
        val parts = listOfNotNull(
            if (texts.isEmpty()) null else fenced(texts.joinToString("\n")),
            when (value) {
                is BlockValue.Table -> tableOf(value)
                is BlockValue.Markdown -> markdown(value.text)
                else -> null
            },
            run.pictures.takeIf { it.isNotEmpty() }?.map(picture)?.reduce { above, below -> above + "\n\n" + below }?.split('\n'),
            run.error?.let(::note),
        )
        return if (parts.isEmpty()) emptyList() else listOf(OPEN) + parts.reduce { above, below -> above + "" + below } + CLOSE
    }

    /** [text] as it is, or shown as text where it would not end before what follows it (a fence or a tag it leaves open, our own comments). */
    private fun markdown(text: String): List<String>? {
        if (text.isBlank()) return null
        val lines = text.replace("\r\n", "\n").trim('\n').split('\n')
        var markers = 0
        var node = Markdown.parse((lines + "" + CLOSE).joinToString("\n")).firstChild
        while (node != null) {
            if (isMarker(node)) markers++
            if (node.next == null && marks(node, CLOSE) && markers == 1) return lines + ""
            node = node.next
        }
        return fenced(text.trim('\n'))
    }

    /** A note that says where and why it failed; the further lines of a long message keep their form in a code block of it. */
    private fun note(error: BlockError): List<String> {
        val lines = error.message.trim().replace("\r\n", "\n").split('\n', limit = 2)
        val rest = lines.getOrNull(1)?.takeIf { it.isNotBlank() }?.let(::fenced).orEmpty()
        return (listOf("[!CAUTION]", "Error" + error.line?.let { ", line $it" }.orEmpty() + ": " + prose(lines[0])) + rest).map { "> $it" }
    }

    private fun fenced(text: String): List<String> {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n')
        var from = maxOf(0, clean.length - CHARACTERS)
        if (from > 0) from = clean.indexOf('\n', from) + 1
        val all = clean.substring(from).split('\n')
        val lines = all.takeLast(LINES)
        val left = clean.substring(0, from).count { it == '\n' } + all.size - lines.size
        var run = 0
        val ticks = clean.maxOf { if (it == '`') ++run else { run = 0; 0 } }
        val fence = "`".repeat(maxOf(3, ticks + 1))
        return listOf(fence) + (if (left > 0) listOf("… $left earlier lines left out") else emptyList()) + lines + fence
    }

    private fun tableOf(table: BlockValue.Table): List<String> {
        val rows = table.rows.take(ROWS)
        val cells = (listOf(table.columns) + rows).map { row -> row.map { escaped(if (it.length > CELL) it.take(CELL) + "…" else it).trim() } }
        val columns = table.columns.indices
        val numbers = columns.map { column -> rows.all { it[column].isEmpty() || it[column].toDoubleOrNull() != null } }
        // Set in columns, as far as that keeps lines short, so the file reads as a table too.
        val widths = columns.map { column -> cells.maxOf { it[column].length }.coerceIn(3, 40) }
        fun line(texts: List<String>) = texts.joinToString(" | ", "| ", " |")
        val lines = cells.map { row -> line(row.mapIndexed { column, text -> if (numbers[column]) text.padStart(widths[column]) else text.padEnd(widths[column]) }) }
        val under = line(widths.mapIndexed { column, width -> if (numbers[column]) "-".repeat(width - 1) + ":" else "-".repeat(width) })
        val left = table.rows.size - rows.size + table.more
        return listOf(lines.first(), under) + lines.drop(1) + if (left > 0) listOf("", "$left more rows left out") else emptyList()
    }

    /** [text] as [escaped], what stands between two backticks in it shown as code. */
    private fun prose(text: String): String {
        val parts = text.split('`')
        if (parts.size % 2 == 0 || parts.indices.any { it % 2 == 1 && parts[it].isBlank() }) return escaped(text)
        return parts.indices.joinToString("`") { if (it % 2 == 1) parts[it] else escaped(parts[it]) }
    }

    /** [text] on one line of a table, its marks standing for themselves. */
    private fun escaped(text: String): String {
        val out = StringBuilder()
        for ((index, c) in text.withIndex()) {
            val before = text.getOrNull(index - 1)
            val after = text.getOrNull(index + 1)
            val escape = when (c) {
                '\\', '*', '[', '<', '~', '$', '|', '`' -> true
                '_' -> before?.isLetterOrDigit() != true || after?.isLetterOrDigit() != true
                '&' -> after != null && (after.isLetter() || after == '#')
                else -> false
            }
            if (escape) out.append('\\')
            out.append(if (c == '\n' || c == '\r' || c == '\t') ' ' else c)
        }
        return out.toString()
    }
}
