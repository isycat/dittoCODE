package ditto.ide.markdown

import ditto.ide.CodeDocuments
import ditto.ide.code.Language
import ditto.ide.code.languages.MarkdownLanguage
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads [file] as a document on a thread of its own, where it is Markdown, as the IDE opens with it: the first
 * [Markdown.parse] of its text as the code editor holds it then takes that reading ([Markdown.preparse]), waiting for it
 * where it is not done. Any other text is read as ever. Returns the thread that reads it.
 */
fun Markdown.readAhead(file: Path): Thread =
    Thread.ofPlatform().daemon().name("ditto markdown read ahead").start {
        if (Language.forFile(file.fileName.toString()) !== MarkdownLanguage) return@start
        // A huge one is read in parts as it shows ([MarkdownSections]), never whole.
        if (runCatching { Files.size(file) }.getOrDefault(Long.MAX_VALUE) > READ_AHEAD_BYTES) return@start
        val text = CodeDocuments.decodeFile(file.filePath)?.let(CodeDocuments::lines) ?: return@start
        preparse(text)
    }

/** The largest file [readAhead] reads: the live view reads a larger one in parts. */
private const val READ_AHEAD_BYTES = 8L shl 20
