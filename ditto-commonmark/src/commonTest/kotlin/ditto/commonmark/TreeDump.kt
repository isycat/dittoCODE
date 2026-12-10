package ditto.commonmark

import ditto.commonmark.ext.footnotes.FootnoteDefinition
import ditto.commonmark.ext.footnotes.FootnoteReference
import ditto.commonmark.ext.gfm.strikethrough.Strikethrough
import ditto.commonmark.ext.gfm.tables.TableCell
import ditto.commonmark.ext.task.list.items.TaskListItemMarker
import ditto.commonmark.node.BulletList
import ditto.commonmark.node.Code
import ditto.commonmark.node.Emphasis
import ditto.commonmark.node.FencedCodeBlock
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
import ditto.commonmark.node.StrongEmphasis
import ditto.commonmark.node.Text
import ditto.commonmark.node.ThematicBreak

/**
 * A parsed tree written out, one node a line, indented by depth: its kind, its fields and its source spans
 * (line:column@input+length). The JVM test writes commonmark-java's trees the same way (JavaTreeDump), so the two
 * compare as text.
 */
fun dump(node: Node): String {
    val out = StringBuilder()
    fun write(n: Node, depth: Int) {
        repeat(depth) { out.append("  ") }
        out.append(n::class.simpleName)
        for ((name, value) in fields(n)) out.append(' ').append(name).append('=').append(quoted(value))
        if (n.sourceSpans.isNotEmpty()) {
            out.append(" @")
            for (s in n.sourceSpans) out.append(' ').append(s.lineIndex).append(':').append(s.columnIndex).append('@').append(s.inputIndex).append('+').append(s.length)
        }
        out.append('\n')
        var child = n.firstChild
        while (child != null) {
            write(child, depth + 1)
            child = child.next
        }
    }
    write(node, 0)
    return out.toString()
}

/** A field's value as the dump writes it: null, a number or a boolean as it is, text in quotes with \n, \t, \" and \\ escaped. */
fun quoted(value: Any?): String = when (value) {
    null -> "null"
    is String -> buildString {
        append('"')
        for (c in value) {
            when (c) {
                '\n' -> append("\\n")
                '\t' -> append("\\t")
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                else -> append(c)
            }
        }
        append('"')
    }
    else -> value.toString()
}

private fun fields(n: Node): List<Pair<String, Any?>> = when (n) {
    is Heading -> listOf("level" to n.level)
    is ThematicBreak -> listOf("literal" to n.literal)
    is HtmlBlock -> listOf("literal" to n.literal)
    is IndentedCodeBlock -> listOf("literal" to n.literal)
    is FencedCodeBlock -> listOf(
        "fenceCharacter" to n.fenceCharacter,
        "openingFenceLength" to n.openingFenceLength,
        "closingFenceLength" to n.closingFenceLength,
        "fenceIndent" to n.fenceIndent,
        "info" to n.info,
        "literal" to n.literal,
    )
    is LinkReferenceDefinition -> listOf("label" to n.label, "destination" to n.destination, "title" to n.title)
    is BulletList -> listOf("marker" to n.marker, "tight" to n.isTight)
    is OrderedList -> listOf("markerDelimiter" to n.markerDelimiter, "markerStartNumber" to n.markerStartNumber, "tight" to n.isTight)
    is ListItem -> listOf("markerIndent" to n.markerIndent, "contentIndent" to n.contentIndent)
    is Text -> listOf("literal" to n.literal)
    is Code -> listOf("literal" to n.literal)
    is Emphasis -> listOf("delimiter" to n.openingDelimiter)
    is StrongEmphasis -> listOf("delimiter" to n.openingDelimiter)
    is Link -> listOf("destination" to n.destination, "title" to n.title)
    is Image -> listOf("destination" to n.destination, "title" to n.title)
    is HtmlInline -> listOf("literal" to n.literal)
    is TableCell -> listOf("header" to n.isHeader, "alignment" to n.alignment, "width" to n.width)
    is Strikethrough -> listOf("delimiter" to n.openingDelimiter)
    is TaskListItemMarker -> listOf("checked" to n.isChecked)
    is FootnoteDefinition -> listOf("label" to n.label)
    is FootnoteReference -> listOf("label" to n.label)
    else -> emptyList()
}
