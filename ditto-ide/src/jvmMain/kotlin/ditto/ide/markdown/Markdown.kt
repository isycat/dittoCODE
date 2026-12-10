package ditto.ide.markdown

import toolkit.files.filePath
import toolkit.files.path
import ditto.commonmark.Extension
import ditto.commonmark.ext.autolink.AutolinkExtension
import ditto.commonmark.ext.footnotes.FootnotesExtension
import ditto.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import ditto.commonmark.ext.gfm.tables.TablesExtension
import ditto.commonmark.ext.task.list.items.TaskListItemsExtension
import ditto.commonmark.node.Node
import ditto.commonmark.parser.IncludeSourceSpans
import ditto.commonmark.parser.Parser
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference

/**
 * Markdown as the IDE reads it: CommonMark (ditto-commonmark, commonmark-java's parser in common Kotlin, which passes all
 * of the CommonMark specification) with GitHub's tables, strikethrough, task lists and links found in text, and
 * footnotes, each node knowing where in the source it stands, which the live view edits by.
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
        val read = ahead.get()
        if (read != null && read.text == text && ahead.compareAndSet(read, null)) return read.document.join()
        return parser.parse(text)
    }

    /**
     * Reads [file] as a document on a thread of its own, where it is Markdown, as the IDE opens with it: the first
     * [parse] of its text as the code editor holds it then takes that reading, waiting for it where it is not done, so
     * the window's first frame does not wait for it on the interface's thread. Any other text is read as ever. Returns
     * the thread that reads it.
     */
    fun readAhead(file: Path): Thread =
        Thread.ofPlatform().daemon().name("ditto markdown read ahead").start {
            if (ditto.ide.code.Language.forFile(file.fileName.toString()) !== ditto.ide.code.languages.MarkdownLanguage) return@start
            // A huge one is read in parts as it shows ([MarkdownSections]), never whole.
            if (runCatching { java.nio.file.Files.size(file) }.getOrDefault(Long.MAX_VALUE) > READ_AHEAD_BYTES) return@start
            val text = ditto.ide.CodeDocuments.decodeFile(file.filePath)?.let(ditto.ide.CodeDocuments::lines) ?: return@start
            val document = CompletableFuture<Node>()
            ahead.set(ReadAhead(text, document))
            document.complete(runCatching { parser.parse(text) }.getOrElse { document.completeExceptionally(it); return@start })
        }

    /** The largest file [readAhead] reads: the live view reads a larger one in parts. */
    private const val READ_AHEAD_BYTES = 8L shl 20

    /** The document [readAhead] is reading or has read, until a [parse] of its text takes it. */
    private val ahead = AtomicReference<ReadAhead?>(null)

    private class ReadAhead(val text: String, val document: CompletableFuture<Node>)
}
