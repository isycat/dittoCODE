package ditto.ide

import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.rust.RustAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import toolkit.files.filePath
import toolkit.files.path
import toolkit.text.loc
import toolkit.ui.model.Edit
import toolkit.ui.model.SharedStep
import toolkit.ui.model.UndoStack
import java.nio.file.Files
import java.nio.file.Path

/**
 * Rust's part in the in-place rename ([InPlaceRename]), as rust-analyzer renames: it says whether the name at the caret
 * can be renamed (`textDocument/prepareRename`), the carets go on its uses here (its references), and Enter applies
 * rust-analyzer's own edits across the workspace (`textDocument/rename`), a module's file renamed with it. Its edits are
 * the truth: a field renamed through a shorthand initialiser `Foo { x }` becomes `Foo { y: x }`, which renaming the same
 * text everywhere gets wrong. One step to undo in every file it changed.
 */
class RustRename(private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope) : InPlaceRename.Language<InPlaceRename.Found> {
    override val name: String get() = "Rust"

    override suspend fun find(text: String, offset: Int): InPlaceRename.Found? {
        val file = document.file.path
        val server = RustAnalyzer.running(file)
        if (server == null) {
            documents.log.info("Nothing to rename at the caret: Rust analysis of ${document.name} is not running")
            return null
        }
        val place = editor.buffer.placeOf(offset)
        server.cannotRename(file, place)?.let { why ->
            documents.log.info("Nothing to rename at the caret: $why")
            return null
        }
        val name = wordAt(text, offset)
        val spans = server.references(file, place, declaration = true)
        val starts = lineStarts(text)
        // The uses here written as the name: a shorthand field's is too, `Self` and a renamed import's alias are not.
        val here = spans.filter { it.file == file }.map { offsetIn(text, starts, it.start) until offsetIn(text, starts, it.end) }
            .filter { it.last < text.length && text.substring(it.first, it.last + 1) == name }.distinct().sortedBy { it.first }
        return InPlaceRename.Found(name, here, spans.map { it.file }.filter { it != file }.distinct().size)
    }

    override fun apply(rename: InPlaceRename.Applying<InPlaceRename.Found>): Job? {
        val file = document.file.path
        val server = RustAnalyzer.running(file)
        // rust-analyzer's edits are of the code as it was: the old name back here first, told to it before it is asked.
        rename.putBack()
        if (server == null) {
            documents.log.warning("${rename.oldName} was not renamed: Rust analysis of ${document.name} is not running")
            return null
        }
        val revision = editor.revision
        return scope.launch {
            val changes = server.rename(file, rename.at, rename.newName)
            if (changes.why != null) {
                documents.log.warning("${rename.oldName} was not renamed: ${changes.why}")
                return@launch
            }
            if (editor.revision != revision) {
                documents.log.warning("${rename.oldName} was not renamed: ${document.name} changed meanwhile")
                return@launch
            }
            // Each open document's history as it was before its first edit, its edits then folded into one step.
            val depths = LinkedHashMap<CodeDocument, Int>()
            depths[document] = rename.depth
            val loose = ArrayList<Pair<String, Edit>>()
            val failed = ArrayList<String>()
            for (part in changes.parts) when (part) {
                is RustAnalyzer.Change.Text -> {
                    val open = documents.documents.firstOrNull { it.file.path == part.file }
                    if (open != null) {
                        depths.getOrPut(open) { open.editor.undo.history.size }
                        if (!edit(open.editor, part.edits)) failed += open.name
                    } else {
                        val written = withContext(Dispatchers.IO) { editOnDisk(part.file, part.edits, rename) }
                        if (written != null) loose += written.file.name to written else failed += part.file.fileName.toString()
                    }
                }
                is RustAnalyzer.Change.Moved -> {
                    val moved = MovedFile(documents, part.from.filePath, part.to.filePath, rename.step)
                    val done = withContext(Dispatchers.IO) { runCatching { moved.apply() } }
                    if (done.isSuccess) loose += part.to.fileName.toString() to moved else failed += "${part.from.fileName} (${done.exceptionOrNull()?.message})"
                }
            }
            val histories = depths.mapNotNull { (open, depth) ->
                val stack: UndoStack = open.editor.undo
                if (stack.fold(depth, rename.step) && stack.history.size > depth) SharedStep.History(open.name, stack) else null
            }
            // One step in every file it changed, undone from any of them (docs/ux-standards.md U8).
            SharedStep.tie(rename.step, histories, loose, documents.log::info)
            val changed = (histories.map { it.document } + loose.map { it.first }).distinct().size
            documents.log.info("Renamed ${rename.oldName} to ${rename.newName} in $changed file${if (changed == 1) "" else "s"}")
            if (failed.isNotEmpty()) documents.log.warning("Some of the rename of ${rename.oldName} was not done, as their files could not be changed: ${failed.joinToString()}")
        }
    }

    companion object {
        // The name around [offset] of [text].
        private fun wordAt(text: String, offset: Int): String {
            val at = offset.coerceIn(0, text.length)
            var from = at
            var to = at
            while (from > 0 && text[from - 1].let { it.isLetterOrDigit() || it == '_' }) from--
            while (to < text.length && text[to].let { it.isLetterOrDigit() || it == '_' }) to++
            return text.substring(from, to)
        }

        /** Makes [edits] (each in the text before any of them, none overlapping) in [editor], its carets kept on the text they stood on; false where it cannot be changed. */
        internal fun edit(editor: CodeEditor, edits: List<RustAnalyzer.Edit>): Boolean {
            if (edits.isEmpty()) return true
            if (editor.readOnly) return false
            val buffer = editor.buffer
            val text = editor.text
            val ranges = edits.map { Triple(buffer.offsetOf(buffer.clamp(it.from)), buffer.offsetOf(buffer.clamp(it.to)), it.text) }.sortedBy { it.first }
            val after = StringBuilder(text)
            for ((from, to, put) in ranges.asReversed()) after.replace(from, to, put)
            val starts = lineStarts(after.toString())
            // A caret where it was in the text around the edits; one inside an edit, at its end.
            fun moved(place: Place): Place {
                val offset = buffer.offsetOf(place)
                var shift = 0
                var inside = -1
                for ((from, end, put) in ranges) {
                    if (from >= offset) break
                    if (end <= offset) shift += put.length - (end - from)
                    else { inside = from + shift + put.length; break }
                }
                val now = if (inside >= 0) inside else offset + shift
                val line = starts.indexOfLast { it <= now }.coerceAtLeast(0)
                return Place(line, now - starts[line])
            }
            return editor.change(
                EditKind.RENAME,
                ranges.map { (from, to, put) -> CodeEditor.Replacement(buffer.placeOf(from), buffer.placeOf(to), put) },
                editor.selections.map { Selection(moved(it.anchor), moved(it.caret)) },
            )
        }

        /**
         * Makes [edits] (in lines and UTF-16 columns of the file's text, any line ends) to [path], a file not open, in its
         * own encoding and line ends; what was written, to undo with the rename, where it was.
         */
        private fun CodeDocuments.editOnDiskOf(path: Path, edits: List<RustAnalyzer.Edit>, title: String): WrittenFile? {
            val bytes = runCatching { Files.readAllBytes(path) }.getOrNull() ?: return null
            val read = runCatching { CodeDocuments.decode(bytes) }.getOrNull() ?: return null
            val raw = read.text
            // Where each line starts, a line ending at `\r\n`, `\r` or `\n`, as the protocol counts lines.
            val starts = ArrayList<Int>().apply { add(0) }
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c == '\r' && i + 1 < raw.length && raw[i + 1] == '\n') i++
                if (c == '\r' || c == '\n') starts += i + 1
                i++
            }
            fun offset(place: Place): Int {
                if (place.line >= starts.size) return raw.length
                val lineEnd = if (place.line + 1 < starts.size) starts[place.line + 1] else raw.length
                return (starts[place.line] + place.column).coerceAtMost(lineEnd)
            }
            val renamed = StringBuilder(raw)
            for (edit in edits.sortedByDescending { offset(it.from) }) renamed.replace(offset(edit.from), offset(edit.to), edit.text)
            return WrittenFile.write(this, path.filePath, bytes, read.encoding, renamed.toString(), title)
        }
    }

    private fun editOnDisk(path: Path, edits: List<RustAnalyzer.Edit>, rename: InPlaceRename.Applying<*>): WrittenFile? =
        documents.editOnDiskOf(path, edits, "Rename {old} to {new}".loc("old" to rename.oldName, "new" to rename.newName))
}
