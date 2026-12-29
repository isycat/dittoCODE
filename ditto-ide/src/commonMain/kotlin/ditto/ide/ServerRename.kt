package ditto.ide

import com.isycat.compose.ditto.Tone
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.lsp.ServerAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import toolkit.text.loc
import toolkit.ui.model.Edit
import toolkit.ui.model.SharedStep
import toolkit.ui.model.UndoStack
import toolkit.files.FilePath

/**
 * A language server's part in the in-place rename ([InPlaceRename]), as the server renames: it says whether the name at
 * the caret can be renamed (`textDocument/prepareRename`), the carets go on its uses here (its references), and Enter
 * applies the server's own edits across the project (`textDocument/rename`), a module's file renamed with it. Its edits
 * are the truth: a Rust field renamed through a shorthand initialiser `Foo { x }` becomes `Foo { y: x }`, which renaming
 * the same text everywhere gets wrong. One step to undo in every file it changed.
 */
class ServerRename(private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope, private val access: ServerAccess) : InPlaceRename.Language<InPlaceRename.Found> {
    override val name: String get() = document.editor.language.displayName

    override suspend fun find(text: String, offset: Int): InPlaceRename.Found? {
        val file = document.file
        val server = access.running(file)
        if (server == null) {
            documents.tell("Nothing to rename at the caret: ${access.analysisName} of ${document.name} is not running", Tone.Quiet, document)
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
        val file = document.file
        val server = access.running(file)
        // The server's edits are of the code as it was: the old name back here first, told to it before it is asked.
        rename.putBack()
        if (server == null) {
            documents.tell("${rename.oldName} was not renamed: ${access.analysisName} of ${document.name} is not running", Tone.Failed, document)
            return null
        }
        val revision = editor.revision
        return scope.launch {
            val changes = server.rename(file, rename.at, rename.newName)
            if (changes.why != null) {
                documents.tell("${rename.oldName} was not renamed: ${changes.why}", Tone.Failed, document)
                return@launch
            }
            if (editor.revision != revision) {
                documents.tell("${rename.oldName} was not renamed: ${document.name} changed meanwhile", Tone.Failed, document)
                return@launch
            }
            // Each open document's history as it was before its first edit, its edits then folded into one step.
            val depths = LinkedHashMap<CodeDocument, Int>()
            depths[document] = rename.depth
            val loose = ArrayList<Pair<String, Edit>>()
            val failed = ArrayList<String>()
            for (part in changes.parts) when (part) {
                is ditto.ide.lsp.Change.Text -> {
                    val open = documents.documents.firstOrNull { it.file == part.file }
                    if (open != null) {
                        depths.getOrPut(open) { open.editor.undo.history.size }
                        if (!edit(open.editor, part.edits)) failed += open.name
                    } else {
                        val written = withContext(ditto.ide.ioDispatcher) { editOnDisk(part.file, part.edits, rename) }
                        if (written != null) loose += written.file.name to written else failed += part.file.name.toString()
                    }
                }
                is ditto.ide.lsp.Change.Moved -> {
                    val moved = MovedFile(documents, part.from, part.to, rename.step)
                    val done = withContext(ditto.ide.ioDispatcher) { runCatching { moved.apply() } }
                    if (done.isSuccess) loose += part.to.name.toString() to moved else failed += "${part.from.name} (${done.exceptionOrNull()?.message})"
                }
            }
            val histories = depths.mapNotNull { (open, depth) ->
                val stack: UndoStack = open.editor.undo
                if (stack.fold(depth, rename.step) && stack.history.size > depth) SharedStep.History(open.name, stack) else null
            }
            // One step in every file it changed, undone from any of them (docs/ux-standards.md U8).
            SharedStep.tie(rename.step, histories, loose, documents.log::info)
            val changed = (histories.map { it.document } + loose.map { it.first }).distinct().size
            documents.tellRenamed(rename.oldName, rename.newName, changed, document, whole = failed.isEmpty())
            if (failed.isNotEmpty()) documents.tell("Some of the rename of ${rename.oldName} was not done, as their files could not be changed: ${failed.joinToString()}", Tone.Warning, document)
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
        internal fun edit(editor: CodeEditor, edits: List<ditto.ide.lsp.Edit>): Boolean {
            if (edits.isEmpty()) return true
            if (editor.readOnly) return false
            val buffer = editor.buffer
            val text = editor.text
            val ranges = edits.map { Triple(buffer.offsetOf(buffer.clamp(it.from)), buffer.offsetOf(buffer.clamp(it.to)), it.text) }.sortedBy { it.first }
            val after = StringBuilder(text)
            for ((from, to, put) in ranges.asReversed()) after.setRange(from, to, put)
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
        private fun CodeDocuments.editOnDiskOf(path: FilePath, edits: List<ditto.ide.lsp.Edit>, title: String): WrittenFile? {
            val bytes = Disk.bytes(path) ?: return null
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
            for (edit in edits.sortedByDescending { offset(it.from) }) renamed.setRange(offset(edit.from), offset(edit.to), edit.text)
            return WrittenFile.write(this, path, bytes, read.encoding, renamed.toString(), title)
        }
    }

    private fun editOnDisk(path: FilePath, edits: List<ditto.ide.lsp.Edit>, rename: InPlaceRename.Applying<*>): WrittenFile? =
        documents.editOnDiskOf(path, edits, "Rename {old} to {new}".loc("old" to rename.oldName, "new" to rename.newName))
}
