package ditto.ide.markdown

import ditto.commonmark.internal.util.Html5Entities
import ditto.commonmark.node.CustomBlock
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.HtmlInline
import ditto.commonmark.node.Node
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.Text as TextNode
import ditto.ide.code.SpellRegions

/**
 * An HTML table whose cells hold Markdown, as GitHub reads one: the HTML blocks that open and close it and every block
 * between them ([members]), read into [rows] of cells, each cell's blocks in order. Text the HTML puts in a cell is a
 * paragraph of its own (its tags inline HTML, its entities read, its white space collapsed); a block between rows, which
 * a browser puts before the table, is in [before].
 */
internal class HtmlTable(val members: List<Node>, val rows: List<HtmlRow>, val before: List<Node>) : CustomBlock() {
    init {
        sourceSpans = members.flatMap { it.sourceSpans }
    }
}

/** A row's [position] counts from 1 among the rows of its own section (CSS's `:nth-child` in its thead, tbody or tfoot, a browser's implicit tbody where none is written). */
internal class HtmlRow(val cells: List<HtmlCell>, val position: Int)

internal class HtmlCell(val head: Boolean, val blocks: List<Node>)

internal object HtmlTables {
    private val TAG = Regex("<(/?)([A-Za-z][A-Za-z0-9-]*)(?:\\s[^>]*)?/?>")
    private val OPEN = Regex("<table(?=[\\s>/])", RegexOption.IGNORE_CASE)
    private val CLOSE = Regex("</table\\s*>", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(?:#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[A-Za-z][A-Za-z0-9]{1,31});")
    private val SPACE = Regex("\\s+")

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
        var cells: ArrayList<HtmlCell>? = null
        var blocks: ArrayList<Node>? = null
        var head = false
        var inSection = 0
        val text = StringBuilder()

        fun flushText() {
            val html = text.toString()
            text.setLength(0)
            if (html.isBlank()) return
            (blocks ?: before) += paragraph(html)
        }
        fun closeCell() {
            flushText()
            val open = blocks ?: return
            (cells ?: ArrayList<HtmlCell>().also { cells = it }) += HtmlCell(head, open)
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
            val html = member.literal
            var at = 0
            for (tag in TAG.findAll(SpellRegions.upToLast(html, '>'))) {
                text.append(html, at, tag.range.first)
                at = tag.range.last + 1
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
                    }
                    "td", "th" -> if (closing) closeCell() else {
                        closeCell()
                        head = tag.groupValues[2].equals("th", ignoreCase = true)
                        blocks = ArrayList()
                    }
                    // Inline HTML in a cell stays with its text.
                    else -> text.append(tag.value)
                }
            }
            text.append(html, at, html.length)
            // What is outside a cell is only white space a browser drops.
            if (blocks == null) text.setLength(0)
        }
        closeRow()
        return HtmlTable(members, rows, before)
    }

    /** A paragraph of [html]: its text with entities read and white space collapsed, its tags inline HTML. */
    private fun paragraph(html: String): Paragraph {
        val paragraph = Paragraph()
        val collapsed = html.replace(SPACE, " ").trim()
        var at = 0
        fun text(until: Int) {
            if (until <= at) return
            val literal = ENTITY.replace(collapsed.substring(at, until)) { Html5Entities.entityToString(it.value) }
            paragraph.appendChild(TextNode(literal))
        }
        for (tag in TAG.findAll(SpellRegions.upToLast(collapsed, '>'))) {
            text(tag.range.first)
            paragraph.appendChild(HtmlInline().apply { literal = tag.value })
            at = tag.range.last + 1
        }
        text(collapsed.length)
        Emojis.split(paragraph, null)
        return paragraph
    }
}
