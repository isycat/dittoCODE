package ditto.ide.markdown

import ditto.commonmark.Extension
import ditto.commonmark.ext.autolink.AutolinkExtension
import ditto.commonmark.ext.footnotes.FootnotesExtension
import ditto.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import ditto.commonmark.ext.gfm.tables.TablesExtension
import ditto.commonmark.ext.task.list.items.TaskListItemsExtension
import ditto.commonmark.node.Node
import ditto.commonmark.parser.IncludeSourceSpans
import ditto.commonmark.parser.Parser
import kotlinx.atomicfu.atomic

/**
 * Markdown as the IDE reads it: CommonMark (ditto-commonmark, commonmark-java's parser in common Kotlin, which passes all
 * of the CommonMark specification) with GitHub's tables, strikethrough, task lists and links found in text,
 * footnotes, alerts, collapsible sections and emoji codes, each node knowing where in the source it stands, which the live view edits by.
 */
object Markdown {
    private val extensions: List<Extension> = listOf(
        TablesExtension.create(),
        StrikethroughExtension.create(),
        TaskListItemsExtension.create(),
        AutolinkExtension.create(),
        FootnotesExtension.create(),
    )

    private val parser: Parser = Parser.builder().extensions(extensions).includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()

    /** [text] read as a document. Safe from any thread. */
    fun parse(text: String): Node {
        val read = ahead.value
        if (read != null && read.text == text && ahead.compareAndSet(read, null)) return read.document
        return read(text)
    }

    private fun read(text: String): Node = parser.parse(text).also {
        // Sections first: a quote in one is no alert.
        DetailsReader.group(it, text)
        Alerts.split(it)
        MarkdownTables.place(it, text)
        Emojis.split(it, text)
    }

    /**
     * Reads [text], the text of the file the IDE opens with, as a document on the calling thread (a thread of its own, off
     * the interface's): the first [parse] of that text then takes this reading, waiting for it where it is not done, so
     * the window's first frame does not wait for it on the interface's thread.
     */
    internal fun preparse(text: String) {
        val read = ReadAhead(text)
        ahead.value = read
        runCatching { read.document }
    }

    /** The document [preparse] is reading or has read, until a [parse] of its text takes it. */
    private val ahead = atomic<ReadAhead?>(null)

    /** Its text's reading, made once by whichever of the read-ahead and the first [parse] comes to it first. */
    private class ReadAhead(val text: String) {
        val document: Node by lazy { read(text) }
    }
}
