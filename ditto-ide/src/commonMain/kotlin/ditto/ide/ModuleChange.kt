package ditto.ide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinEdit
import toolkit.ui.model.SharedStep
import kotlinx.coroutines.IO
import toolkit.files.FilePath
import toolkit.files.FileProblem
import toolkit.files.systemFiles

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
        documents: CodeDocuments, here: CodeDocument, title: String, files: Map<FilePath, Pair<String, List<KotlinEdit>>>,
        selection: (CodeEditor) -> List<Selection>,
    ): List<String> {
        val skipped = ArrayList<String>()
        val histories = ArrayList<SharedStep.History>()
        val onDisk = LinkedHashMap<FilePath, Pair<String, List<KotlinEdit>>>()
        for ((path, change) in files) {
            val (text, edits) = change
            val open = documents.documents.firstOrNull { it.file == path }
            if (open == null) {
                onDisk[path] = change
                continue
            }
            val editor = open.editor
            if (editor.readOnly || editor.text != text) {
                skipped += path.name
                continue
            }
            val buffer = editor.buffer
            val replacements = edits.map { CodeEditor.Replacement(buffer.placeOf(it.start), buffer.placeOf(it.end), it.text) }
            val made = editor.change(EditKind.INTENTION, replacements, if (open === here) selection(editor) else editor.selections, title = title)
            if (made) histories += SharedStep.History(open.name, editor.undo)
        }
        val written = withContext(Dispatchers.IO) { onDisk.mapNotNull { (path, change) -> write(documents, path, change.first, change.second, title, skipped) } }
        SharedStep.tie(title, histories, written.map { it.file.name to it }, documents.log::info)
        return skipped
    }

    /**
     * Makes [edits] to the file at [path] (offsets in [text], the file as an editor reads it: `\n` line ends, no byte
     * order mark), in its own encoding and line ends, where it still holds [text]; what was written, to undo with the
     * change.
     */
    private suspend fun write(documents: CodeDocuments, path: FilePath, text: String, edits: List<KotlinEdit>, title: String, skipped: MutableList<String>): WrittenFile? {
        val bytes = try {
            systemFiles.read(path)
        } catch (_: FileProblem) {
            return null
        }
        val read = runCatching { CodeDocuments.decode(bytes) }.getOrNull() ?: return null
        val raw = read.text
        val lineEnd = when {
            "\r\n" in raw -> "\r\n"
            '\r' in raw -> "\r"
            else -> "\n"
        }
        if (raw.replace("\r\n", "\n").replace('\r', '\n') != text) {
            skipped += path.name
            return null
        }
        val made = StringBuilder(text)
        for (edit in edits.sortedByDescending { it.start }) made.setRange(edit.start, edit.end, edit.text)
        val out = if (lineEnd == "\n") made.toString() else made.toString().replace("\n", lineEnd)
        return WrittenFile.write(documents, path, bytes, read.encoding, out, title)
    }
}
