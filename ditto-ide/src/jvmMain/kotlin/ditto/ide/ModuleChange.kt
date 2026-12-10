package ditto.ide

import toolkit.files.filePath
import toolkit.files.path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinIntentions
import toolkit.ui.model.Edit
import toolkit.ui.model.SharedStep
import java.nio.file.Files
import java.nio.file.Path

/**
 * A refactoring's change across the module's files, made as one step (docs/ux-standards.md U8): in each file open, in
 * its editor, one step to undo there; in the rest, on disk, undone with it; all of them tied, undone from any.
 */
internal object ModuleChange {
    /**
     * Makes [files] (each file's text as the change was worked out on, and the edits to it), named [title]: in [here]'s
     * editor, its carets then [selection] of the text made, in other files' open, and on disk in the rest. A file whose
     * text is no longer the one worked out on is left as it is, and named in what this gives.
     */
    suspend fun make(
        documents: CodeDocuments, here: CodeDocument, title: String, files: Map<Path, Pair<String, List<KotlinIntentions.Edit>>>,
        selection: (CodeEditor) -> List<Selection>,
    ): List<String> {
        val skipped = ArrayList<String>()
        val histories = ArrayList<SharedStep.History>()
        val onDisk = LinkedHashMap<Path, Pair<String, List<KotlinIntentions.Edit>>>()
        for ((path, change) in files) {
            val (text, edits) = change
            val open = documents.documents.firstOrNull { it.file.path == path }
            if (open == null) {
                onDisk[path] = change
                continue
            }
            val editor = open.editor
            if (editor.readOnly || editor.text != text) {
                skipped += path.fileName.toString()
                continue
            }
            val buffer = editor.buffer
            val replacements = edits.map { CodeEditor.Replacement(buffer.placeOf(it.start), buffer.placeOf(it.end), it.text) }
            val made = editor.change(EditKind.INTENTION, replacements, if (open === here) selection(editor) else editor.selections, title = title)
            if (made) histories += SharedStep.History(open.name, editor.undo)
        }
        val written = withContext(Dispatchers.IO) { onDisk.mapNotNull { (path, change) -> write(documents, path, change.first, change.second, title, skipped) } }
        SharedStep.tie(title, histories, written.map { it.path.fileName.toString() to it }, documents.log::info)
        return skipped
    }

    /**
     * Makes [edits] to the file at [path] (offsets in [text], the file as an editor reads it: `\n` line ends, no byte
     * order mark), in its own encoding and line ends, where it still holds [text]; what was written, to undo with the
     * change.
     */
    private fun write(documents: CodeDocuments, path: Path, text: String, edits: List<KotlinIntentions.Edit>, title: String, skipped: MutableList<String>): Written? {
        val bytes = runCatching { Files.readAllBytes(path) }.getOrNull() ?: return null
        val read = runCatching { CodeDocuments.decode(bytes) }.getOrNull() ?: return null
        val raw = read.text
        val lineEnd = when {
            "\r\n" in raw -> "\r\n"
            '\r' in raw -> "\r"
            else -> "\n"
        }
        if (raw.replace("\r\n", "\n").replace('\r', '\n') != text) {
            synchronized(skipped) { skipped += path.fileName.toString() }
            return null
        }
        val made = StringBuilder(text)
        for (edit in edits.sortedByDescending { it.start }) made.replace(edit.start, edit.end, edit.text)
        val out = if (lineEnd == "\n") made.toString() else made.toString().replace("\n", lineEnd)
        return written(documents, path, bytes, read.encoding, out, title)
    }

    /** Writes [out] over the file at [path], which held [before], in [encoding] (UTF-8 where it cannot hold it, as a document saves it). */
    fun written(documents: CodeDocuments, path: Path, before: ByteArray, encoding: TextEncoding, out: String, title: String): Written? {
        val kept = if (encoding.charset != TextCharset.UTF_8 && !encoding.charset.canEncode(out)) TextEncoding.UTF_8 else encoding
        val after = kept.encode(out)
        return runCatching { CodeDocuments.writeWhole(path.filePath, after) }
            .onFailure { documents.log.error("Could not write ${path.fileName}: ${it.message}", it) }
            .map { Written(path, before, after, title) }.getOrNull()
    }

    /**
     * A file not open that a change wrote, [before] to [after], undone and redone with the change's step in the files
     * open: only where the file holds what the change left (or, redone, what it found), never over a change made since.
     */
    class Written(val path: Path, private val before: ByteArray, private val after: ByteArray, override val name: String) : Edit {
        override fun apply() = swap(before, after)
        override fun revert() = swap(after, before)

        private fun swap(from: ByteArray, to: ByteArray) {
            check(Files.readAllBytes(path).contentEquals(from)) { "it changed since" }
            CodeDocuments.writeWhole(path.filePath, to)
        }
    }
}
