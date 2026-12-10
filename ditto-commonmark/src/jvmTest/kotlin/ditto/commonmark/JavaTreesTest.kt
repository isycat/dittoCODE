package ditto.commonmark

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.footnotes.FootnoteDefinition
import org.commonmark.ext.footnotes.FootnoteReference
import org.commonmark.ext.footnotes.FootnotesExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.LinkReferenceDefinition
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser

/**
 * The trees the common tests expect (src/commonTest/resources/<spec>.dump) are commonmark-java 0.32.0's, written as
 * [dump] writes the port's. With -Pditto.commonmark.writeDumps (system property ditto.commonmark.writeDumps) it writes
 * them instead.
 */
class JavaTreesTest {
    @Test
    fun specDumpIsCommonmarkJavas() {
        val parser = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()
        checkOrWrite("spec.txt", "spec.dump") { javaDump(parser.parse(it)) }
    }

    @Test
    fun extensionDumpsAreCommonmarkJavas() {
        val extensions = listOf(
            TablesExtension.create(),
            StrikethroughExtension.create(),
            TaskListItemsExtension.create(),
            AutolinkExtension.create(),
            FootnotesExtension.create(),
        )
        val parser = Parser.builder().extensions(extensions).includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()
        checkOrWrite("gfm-spec.txt", "gfm-spec.dump") { javaDump(parser.parse(it)) }
        checkOrWrite("extensions.txt", "extensions.dump") { javaDump(parser.parse(it)) }
        val options = Parser.builder().extensions(
            listOf(
                TablesExtension.create(),
                StrikethroughExtension.builder().requireTwoTildes(true).build(),
                TaskListItemsExtension.create(),
                AutolinkExtension.builder().linkTypes(org.commonmark.ext.autolink.AutolinkType.URL).build(),
                FootnotesExtension.builder().inlineFootnotes(true).build(),
            ),
        ).includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()
        checkOrWrite("extensions.txt", "extensions-options.dump") { javaDump(options.parse(it)) }
    }

    private fun checkOrWrite(specFile: String, dumpFile: String, parse: (String) -> String) {
        val text = buildString {
            for (example in specExamples(testResource(specFile))) {
                append("### ").append(example.number).append('\n')
                append(parse(example.markdown))
            }
        }
        val file = File("src/commonTest/resources/$dumpFile")
        if (System.getProperty("ditto.commonmark.writeDumps") != null) file.writeText(text) else assertEquals(text, file.readText())
    }
}

/** commonmark-java's tree written as [dump] writes the port's. */
fun javaDump(node: Node): String {
    val out = StringBuilder()
    fun write(n: Node, depth: Int) {
        repeat(depth) { out.append("  ") }
        out.append(n.javaClass.simpleName)
        for ((name, value) in javaFields(n)) out.append(' ').append(name).append('=').append(quoted(value))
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

private fun javaFields(n: Node): List<Pair<String, Any?>> = when (n) {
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
