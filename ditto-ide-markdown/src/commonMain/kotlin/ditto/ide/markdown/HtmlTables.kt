package ditto.ide.markdown

import ditto.commonmark.node.CustomBlock
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.HtmlInline
import ditto.commonmark.node.Node
import ditto.commonmark.node.Paragraph
import ditto.ide.code.SpellRegions

/**
 * An HTML table whose cells hold Markdown, as GitHub reads one: the HTML blocks that open and close it and every block
 * between them ([members]), read into [rows] of cells, each cell's blocks in order. Text the HTML puts in a cell is a
 * paragraph of its own (its tags inline HTML, its entities read, its white space collapsed); a block between rows, which
 * a browser puts before the table, is in [before].
 */
internal class HtmlTable(
    val members: List<Node>,
    val rows: List<HtmlRow>,
    val before: List<Node>,
    /** The paragraphs made of the HTML's own text, which have no source of their own. */
    val own: Set<Node>,
) : CustomBlock() {
    init {
        sourceSpans = members.flatMap { it.sourceSpans }
    }
}

/** A row's [position] counts from 1 among the rows of its own section (CSS's `:nth-child` in its thead, tbody or tfoot, a browser's implicit tbody where none is written). */
internal class HtmlRow(val cells: List<HtmlCell>, val position: Int)

/** A cell: its [align] attribute's side, its row's where it has none; [at] is where its content begins in the source. */
internal class HtmlCell(val head: Boolean, val blocks: List<Node>, val align: String?, val at: Int)

internal object HtmlTables {
    private val TAG = Regex("<(/?)([A-Za-z][A-Za-z0-9-]*)(?:\\s[^>]*)?/?>")
    private val OPEN = Regex("<table(?=[\\s>/])", RegexOption.IGNORE_CASE)
    private val CLOSE = Regex("</table\\s*>", RegexOption.IGNORE_CASE)
    private val SPACE = Regex("\\s+")
    private val ALIGN = Regex("\\salign\\s*=\\s*[\"']?(left|center|right)", RegexOption.IGNORE_CASE)
    private val COMMENT = Regex("<!--[\\s\\S]*?-->|<![A-Za-z][^>]*>|<\\?[\\s\\S]*?\\?>")
    private val ANY_TAG = Regex("</?[A-Za-z][^<>\"']*(?:(?:\"[^\"]*\"|'[^']*')[^<>\"']*)*>")
    private val DRAWS = Regex("<(?:img|picture|video|audio|iframe|svg|hr|input|math|canvas|object|embed|table)(?=[\\s>/])", RegexOption.IGNORE_CASE)

    // What a table's cells are not drawn with: blocks that would lose their shape, and things that would not be there.
    private val UNDRAWN = Regex(
        "<(?:ul|ol|dl|pre|blockquote|h[1-6]|hr|details|svg|math|video|audio|iframe|object|canvas|textarea|select|script|style)(?=[\\s>/])",
        RegexOption.IGNORE_CASE,
    )
    private val SPANNING = Regex("\\s(?:col|row)span\\s*=(?![\\s\"']*1(?![0-9]))", RegexOption.IGNORE_CASE)

    /** Whether an HTML block of [html] shows anything on GitHub: not one of only comments and tags that draw nothing. */
    fun shows(html: String): Boolean {
        val bare = COMMENT.replace(html, "")
        return DRAWS.containsMatchIn(bare) || ANY_TAG.replace(SpellRegions.upToLast(bare, '>').toString(), "").isNotBlank() ||
            bare.substring(bare.lastIndexOf('>') + 1).isNotBlank()
    }

    /**
     * The table [block] holds whole, written without a blank line; null where it holds none, or one that cannot be drawn
     * with everything in it, which then shows as its source.
     */
    fun single(block: HtmlBlock): HtmlTable? {
        val html = COMMENT.replace(block.literal, "")
        if (OPEN.findAll(html).count() != 1) return null
        val close = CLOSE.findAll(html).singleOrNull() ?: return null
        if (UNDRAWN.containsMatchIn(html) || SPANNING.containsMatchIn(html)) return null
        // What follows the table in the block would be lost.
        if (ANY_TAG.replace(html.substring(close.range.last + 1), "").isNotBlank()) return null
        return read(listOf(block)).takeIf { it.rows.isNotEmpty() }
    }

    /** How many tables [html] leaves open: those it opens less those it closes. */
    fun depth(html: String): Int = OPEN.findAll(html).count() - CLOSE.findAll(html).count()

    /**
     * [blocks] with each run that an HTML block opening a table begins, up to the HTML block closing it (or the end),
     * made one [HtmlTable].
     */
    fun group(blocks: List<Node>): List<Node> {
        if (blocks.none { it is HtmlBlock && depth(it.literal) > 0 }) return blocks
        val out = ArrayList<Node>(blocks.size)
        var i = 0
        while (i < blocks.size) {
            val block = blocks[i]
            var open = if (block is HtmlBlock) depth(block.literal) else 0
            if (open <= 0) {
                out += block
                i++
                continue
            }
            var j = i + 1
            while (j < blocks.size && open > 0) {
                val next = blocks[j]
                if (next is HtmlBlock) open += depth(next.literal)
                j++
            }
            out += read(blocks.subList(i, j).toList())
            i = j
        }
        return out
    }

    /** The table [members] make. */
    fun read(members: List<Node>): HtmlTable {
        val rows = ArrayList<HtmlRow>()
        val before = ArrayList<Node>()
        val own = HashSet<Node>()
        var cells: ArrayList<HtmlCell>? = null
        var blocks: ArrayList<Node>? = null
        var head = false
        var align: String? = null
        var rowAlign: String? = null
        var at = -1
        var inSection = 0
        val text = StringBuilder()

        fun flushText() {
            val html = text.toString()
            text.setLength(0)
            if (html.isBlank()) return
            val paragraph = paragraph(html)
            own += paragraph
            (blocks ?: before) += paragraph
        }
        fun closeCell() {
            flushText()
            val open = blocks ?: return
            (cells ?: ArrayList<HtmlCell>().also { cells = it }) += HtmlCell(head, open, align, at)
            blocks = null
        }
        fun closeRow() {
            closeCell()
            cells?.let { if (it.isNotEmpty()) rows += HtmlRow(it, ++inSection) }
            cells = null
        }

        for (member in members) {
            if (member !is HtmlBlock) {
                flushText()
                (blocks ?: before) += member
                continue
            }
            // Comments are not shown; as spaces they leave every other character where it was.
            val html = COMMENT.replace(member.literal) { match -> match.value.map { if (it == '\n') '\n' else ' ' }.joinToString("") }
            var done = 0
            for (tag in TAG.findAll(SpellRegions.upToLast(html, '>'))) {
                text.append(html, done, tag.range.first)
                done = tag.range.last + 1
                val closing = tag.groupValues[1] == "/"
                when (tag.groupValues[2].lowercase()) {
                    "table", "thead", "tbody", "tfoot", "colgroup", "col", "caption" -> {
                        flushText()
                        // Each section counts its own rows, as `:nth-child` does.
                        closeRow()
                        inSection = 0
                    }
                    "tr" -> if (closing) closeRow() else {
                        closeRow()
                        cells = ArrayList()
                        rowAlign = alignOf(tag.value)
                    }
                    "td", "th" -> if (closing) closeCell() else {
                        closeCell()
                        head = tag.groupValues[2].equals("th", ignoreCase = true)
                        align = alignOf(tag.value) ?: rowAlign
                        at = sourceOf(member, done)
                        blocks = ArrayList()
                    }
                    // A paragraph of its own.
                    "p", "div" -> flushText()
                    // Inline HTML in a cell stays with its text.
                    else -> text.append(tag.value)
                }
            }
            text.append(html, done, html.length)
            // What is outside a cell is only white space a browser drops.
            if (blocks == null) text.setLength(0)
        }
        closeRow()
        return HtmlTable(members, rows, before, own)
    }

    private fun alignOf(tag: String): String? = ALIGN.find(tag)?.groupValues?.get(1)?.lowercase()

    /** Where character [index] of [block]'s literal, a line of it for each of its source spans, stands in the source. */
    private fun sourceOf(block: HtmlBlock, index: Int): Int {
        var left = index
        for (span in block.sourceSpans) {
            if (left <= span.length) return span.inputIndex + left
            left -= span.length + 1
        }
        return endOf(block) ?: -1
    }

    /** A paragraph of [html]: its white space collapsed, its entities read, its tags the Markdown they mean or inline HTML. */
    private fun paragraph(html: String): Paragraph {
        val paragraph = Paragraph()
        DetailsReader.inline(html.replace(SPACE, " ").trim(), paragraph)
        Emojis.split(paragraph, null)
        return paragraph
    }
}
