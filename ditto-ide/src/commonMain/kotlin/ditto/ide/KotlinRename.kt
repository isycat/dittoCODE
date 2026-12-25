package ditto.ide

import com.isycat.compose.ditto.Tone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinAnalyses
import ditto.ide.code.kotlin.KotlinUses
import toolkit.text.loc
import toolkit.ui.model.Edit
import toolkit.ui.model.SharedStep
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import toolkit.files.FilePath
import toolkit.files.FileProblem
import toolkit.files.systemFiles

/**
 * Kotlin's part in the in-place rename ([InPlaceRename]): the uses of a declaration in the project's sources, as the Kotlin
 * compiler finds them, renamed in the module's other files as the name typed here (open ones in their editors, the rest
 * on disk, off the UI thread), one step to undo in every file.
 */
class KotlinRename(private val analyses: KotlinAnalyses, private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope) : InPlaceRename.Language<KotlinRename.Uses> {
    /** A Kotlin name's uses: here, and in the other files as they were when the rename began. */
    class Uses(name: String, here: List<IntRange>, val byFile: Map<FilePath, List<IntRange>>) : InPlaceRename.Found(name, here, byFile.size)

    override val name: String get() = "Kotlin"

    override suspend fun find(text: String, offset: Int): Uses? {
        val uses = analyses.uses(document.file.text, text, offset, documents.sourceDirectory?.text, documents.openKotlinTexts(), exact = false, conventions = false)?.files()
        if (uses == null) {
            documents.tell("Nothing to rename at the caret: it names nothing declared in the project's sources", Tone.Quiet, document)
            return null
        }
        val here = document.file
        return Uses(uses.name, uses.byFile[here].orEmpty(), uses.byFile - here)
    }

    override fun apply(rename: InPlaceRename.Applying<Uses>): Job? {
        val oldName = rename.oldName
        val newName = rename.newName
        val step = rename.step
        // The name as typed here, a key at a time, one step.
        val here = if (editor.undo.fold(rename.depth, step)) editor.undo.nextUndo else null
        val skipped = ArrayList<String>()
        val onDisk = LinkedHashMap<FilePath, List<IntRange>>()
        val open = renameOpen(documents, rename.found.byFile, oldName, newName, skipped, onDisk)
        val histories = listOf(SharedStep.History(document.name, editor.undo, here)) + open
        // One step in every file it changes, undone from any of them (docs/ux-standards.md U8), whole from here: the
        // files not open are written after, and an undo or redo before one is written is followed there.
        val parts = onDisk.keys.map { OnDisk(documents, it, renameTitle(oldName, newName)) }
        SharedStep.tie(step, histories, parts.map { it.file.name to it }, documents.log::info)
        return scope.launch {
            val written = withContext(ditto.ide.ioDispatcher) { parts.mapNotNull { it.land(renameOnDisk(it.file, onDisk.getValue(it.file), oldName, newName, skipped)) } }
            documents.tellRenamed(oldName, newName, 1 + open.size + written.size, document, whole = open.size + written.size == rename.found.byFile.size)
            if (skipped.isNotEmpty()) documents.tell("Some uses of $oldName were not renamed, as their files changed since: ${skipped.distinct().joinToString()}", Tone.Warning, document)
        }
    }

    /** What a rename asked for whole ([rename]) did: [why] it did nothing, or the documents open that it changed and where the name it was asked at now begins. */
    class Renamed(val why: String?, val oldName: String, val at: Int, val changed: List<CodeDocument>)

    companion object {
        /**
         * Renames what the name at [offset] of [document] stands for to [newName] at once, in every file of the module
         * that uses it: here and in the other files open as one step to undo in each, the rest on disk. Nothing is
         * saved: the documents it changed are in what it gives.
         */
        suspend fun rename(analyses: KotlinAnalyses, documents: CodeDocuments, document: CodeDocument, offset: Int, newName: String): Renamed {
            val editor = document.editor
            fun not(why: String) = Renamed(why, "", offset, emptyList())
            if (!KOTLIN_NAME.matches(newName)) return not("$newName is not a name Kotlin code can use")
            if (editor.readOnly) return not("${document.name} cannot be changed")
            val text = editor.text
            val revision = editor.revision
            val uses = analyses.uses(document.file.text, text, offset, documents.sourceDirectory?.text, documents.openKotlinTexts(), exact = false, conventions = false)?.files()
                ?: return not("it names nothing the project's code declares")
            if (editor.revision != revision) return not("the code changed meanwhile")
            if (uses.name == newName) return Renamed(null, uses.name, offset, emptyList())
            val here = document.file
            val ranges = uses.byFile[here].orEmpty()
            val changed = ArrayList<CodeDocument>()
            val histories = ArrayList<SharedStep.History>()
            var at = offset
            if (ranges.isNotEmpty()) {
                // The name asked at, where it is once those before it are renamed, is left selected.
                val asked = ranges.firstOrNull { offset in it.first..it.last + 1 } ?: ranges.first()
                at = asked.first + ranges.count { it.first < asked.first } * (newName.length - uses.name.length)
                val after = StringBuilder(text)
                for (range in ranges.sortedByDescending { it.first }) after.setRange(range.first, range.last + 1, newName)
                val line = after.substring(0, at).count { it == '\n' }
                val column = at - (after.lastIndexOf("\n", at - 1) + 1)
                editor.change(
                    EditKind.RENAME,
                    ranges.map { CodeEditor.Replacement(editor.buffer.placeOf(it.first), editor.buffer.placeOf(it.last + 1), newName) },
                    listOf(Selection(Place(line, column), Place(line, column + newName.length))),
                )
                changed += document
                histories += SharedStep.History(document.name, editor.undo)
            }
            val skipped = ArrayList<String>()
            val onDisk = LinkedHashMap<FilePath, List<IntRange>>()
            val open = renameOpen(documents, uses.byFile - here, uses.name, newName, skipped, onDisk)
            histories += open
            changed += open.map { history -> documents.documents.first { it.editor.undo === history.stack } }
            // One step in every file it changes, undone from any of them (docs/ux-standards.md U8), whole before the
            // files not open are written, as [apply] ties it.
            val parts = onDisk.keys.map { OnDisk(documents, it, renameTitle(uses.name, newName)) }
            SharedStep.tie("Rename ${uses.name} to $newName", histories, parts.map { it.file.name to it }, documents.log::info)
            val written = withContext(ditto.ide.ioDispatcher) { parts.mapNotNull { it.land(renameOnDisk(it.file, onDisk.getValue(it.file), uses.name, newName, skipped)) } }
            documents.tellRenamed(uses.name, newName, changed.size + written.size, document, whole = changed.size + written.size == (uses.byFile.keys + here).size)
            if (skipped.isNotEmpty()) documents.tell("Some uses of ${uses.name} were not renamed, as their files changed since: ${skipped.distinct().joinToString()}", Tone.Warning, document)
            return Renamed(null, uses.name, at, changed)
        }

        /**
         * Renames [uses] in the files among them that are open, in their editors, one step to undo in each, giving
         * each document's step; those not open are left in [onDisk], and files whose text is no longer as the uses
         * were found in are named in [skipped].
         */
        private fun renameOpen(
            documents: CodeDocuments, uses: Map<FilePath, List<IntRange>>, oldName: String, newName: String, skipped: MutableList<String>, onDisk: MutableMap<FilePath, List<IntRange>>,
        ): List<SharedStep.History> {
            val changed = ArrayList<SharedStep.History>()
            for ((path, ranges) in uses) {
                val open = documents.documents.firstOrNull { it.file == path }
                if (open == null) {
                    onDisk[path] = ranges
                    continue
                }
                val target = open.editor
                val text = target.text
                // Only where the old name still stands where it was found.
                val still = ranges.filter { it.last < text.length && text.substring(it.first, it.last + 1) == oldName }
                if (still.size < ranges.size) skipped += path.name
                if (still.isEmpty()) continue
                target.change(EditKind.RENAME, still.map { CodeEditor.Replacement(target.buffer.placeOf(it.first), target.buffer.placeOf(it.last + 1), newName) }, target.selections)
                changed += SharedStep.History(open.name, target.undo)
            }
            return changed
        }

        private val KOTLIN_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

        private fun renameTitle(oldName: String, newName: String) = "Rename {old} to {new}".loc("old" to oldName, "new" to newName)

        /**
         * [ranges] (offsets in the text as an editor reads it: `\n` line ends, no byte order mark) of the file at [path]
         * renamed, in its own encoding and line ends: what to write ([OnDisk.land]), or null where nothing is.
         */
        private suspend fun renameOnDisk(path: FilePath, ranges: List<IntRange>, oldName: String, newName: String, skipped: MutableList<String>): DiskRename? {
            val bytes = try {
                systemFiles.read(path)
            } catch (_: FileProblem) {
                return null
            }
            val read = runCatching { CodeDocuments.decode(bytes) }.getOrNull() ?: return null
            val raw = read.text
            // Offsets in the editor's text, mapped onto the file's own, whose line ends may be `\r\n` or `\r`.
            val toRaw = IntArray(raw.length + 1)
            var r = 0
            var n = 0
            while (r < raw.length) {
                toRaw[n] = r
                r += if (raw[r] == '\r' && r + 1 < raw.length && raw[r + 1] == '\n') 2 else 1
                n++
            }
            toRaw[n] = raw.length
            val still = ranges.filter { it.last + 1 <= n && raw.substring(toRaw[it.first], toRaw[it.last + 1]) == oldName }
            if (still.size < ranges.size) skipped += path.name
            if (still.isEmpty()) return null
            val renamed = StringBuilder(raw)
            for (range in still.sortedByDescending { it.first }) renamed.setRange(toRaw[range.first], toRaw[range.last + 1], newName)
            return DiskRename(bytes, read.encoding, renamed.toString())
        }
    }

    /** A file's text renamed ([out], in [encoding]), to write where the file still holds [before]. */
    private class DiskRename(val before: ByteArray, val encoding: TextEncoding, val out: String)

    /**
     * A file not open, [file], in a rename's step from the moment the step is tied, written once its text is renamed
     * ([land]): undone before that, it is not written, and redone, it is then; undone or redone after, the file is.
     * Each under one lock, so the step undoes and redoes whole whichever comes first.
     */
    private class OnDisk(private val documents: CodeDocuments, val file: FilePath, override val name: String) : Edit {
        private val lock = SynchronizedObject()
        private var renamed: DiskRename? = null
        private var landed = false
        private var wanted = true
        private var tried = false
        private var written: WrittenFile? = null

        /** [renamed] (null for nothing to write) in, written where the step is not undone; what was written. */
        fun land(renamed: DiskRename?): WrittenFile? = synchronized(lock) {
            this.renamed = renamed
            landed = true
            if (wanted) write()
            written
        }

        override fun apply() {
            synchronized(lock) {
                wanted = true
                if (!landed) return
                if (tried) written?.apply() else write()
            }
        }

        override fun revert() {
            synchronized(lock) {
                wanted = false
                if (landed) written?.revert()
            }
        }

        // Only over the text it was renamed from, as [WrittenFile] undoes and redoes.
        private fun write() {
            tried = true
            val renamed = renamed ?: return
            if (Disk.bytes(file)?.contentEquals(renamed.before) != true) return
            written = WrittenFile.write(documents, file, renamed.before, renamed.encoding, renamed.out, name)
        }
    }
}

/** The uses by their files. */
private fun KotlinUses.files(): FileUses = FileUses(name, byFile.mapKeys { FilePath.of(it.key) })

private class FileUses(val name: String, val byFile: Map<FilePath, List<IntRange>>)
