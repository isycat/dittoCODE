package ditto.ide

import toolkit.files.path
import toolkit.files.filePath
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinColouring
import toolkit.text.loc
import toolkit.ui.model.Edit
import toolkit.ui.model.SharedStep
import java.nio.file.Files
import java.nio.file.Path

/**
 * In-place rename of a Kotlin declaration, as IntelliJ's Shift+F6: every use of the name in this file gets a caret
 * and its whole name selected, so what is typed renames them all at once; Enter then renames its uses in the module's
 * other files too (open ones in their editors, the rest on disk, off the UI thread), and Esc puts the old name back.
 * The rename ends as Esc does once the carets leave the names (a click elsewhere, an edit that is not the name's).
 */
class KotlinRename(private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope) {
    /** A rename under way: the old name, and its uses in the other files as they were when it began. */
    class Renaming(val oldName: String, val elsewhere: Map<Path, List<IntRange>>, val depth: Int)

    var renaming by mutableStateOf<Renaming?>(null)
        private set

    // Where each use here begins, moved with every edit while the rename lasts, and which one the primary caret is on.
    private var starts: List<Place> = emptyList()
    private var primaryUse = 0
    private var listening: AutoCloseable? = null

    /** Starts renaming what the name at the caret stands for; returns the work of finding its uses, done once it has begun or found none. */
    fun start(): Job {
        val text = editor.text
        val offset = editor.buffer.offsetOf(editor.primary.caret)
        val revision = editor.revision
        return scope.launch {
            val uses = try {
                KotlinColouring.uses(document.file.path, text, offset, documents.kotlinSources, documents.openKotlin())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                // Said as what went wrong, not taken for there being nothing to rename.
                documents.log.error("Finding the uses to rename in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                return@launch
            }
            if (uses == null) {
                documents.log.info("Nothing to rename at the caret: it names nothing declared in the game's sources")
                return@launch
            }
            if (editor.revision != revision) return@launch
            val here = document.file.path
            val ranges = uses.byFile[here].orEmpty()
            if (ranges.isEmpty()) return@launch
            // The use at the caret is the primary selection, as typing follows it.
            val selections = ranges.map { Selection(editor.buffer.placeOf(it.first), editor.buffer.placeOf(it.last + 1)) }
            val primary = ranges.indexOfFirst { offset in it.first..it.last + 1 }.coerceAtLeast(0)
            starts = selections.map { it.anchor }
            primaryUse = primary
            listening = editor.buffer.listen { change -> starts = starts.map(change::map) }
            editor.select(selections, primary)
            // The edits done from here on, the name typed a key at a time, are the rename's step here as it ends.
            renaming = Renaming(uses.name, uses.byFile - here, editor.undo.history.size)
        }
    }

    /** The name the uses here now have, while every caret stands on one of them; null once they do not. */
    private fun currentName(): String? {
        val words = starts.map { wordFrom(it) ?: return null }
        val name = words.first()
        if (words.any { it != name } || editor.selections.size != starts.size) return null
        fun onName(place: Place) = starts.any { it.line == place.line && place.column in it.column..it.column + name.length }
        return name.takeIf { editor.selections.all { onName(it.anchor) && onName(it.caret) } }
    }

    /** The name that begins at [place] (empty where none does), or null where the line is shorter than that. */
    private fun wordFrom(place: Place): String? {
        if (place.line >= editor.buffer.lineCount) return null
        val line = editor.buffer.line(place.line)
        if (place.column > line.length) return null
        var to = place.column
        while (to < line.length && (line[to].isLetterOrDigit() || line[to] == '_')) to++
        return line.substring(place.column, to)
    }

    /** Ends the rename here: the uses are no longer followed. */
    private fun end() {
        renaming = null
        listening?.close()
        listening = null
    }

    /** The editor's revision the rename last looked at as it followed the carets ([follow]); -1 before it has. */
    var followed = -1L
        private set

    /** Ends the rename, putting the old name back, once the carets no longer stand on the names. */
    suspend fun follow() {
        snapshotFlow { editor.selections to editor.revision }.collect { (_, revision) ->
            renaming?.let { now -> if (currentName() == null) cancel(now) }
            followed = revision
        }
    }

    /** Shift+F6 starts; while renaming, Enter applies to the other files and Esc puts the old name back. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val now = renaming
        if (now == null) {
            // F2 (ux-standards K13a) and Shift+F6 (IntelliJ's) both rename the symbol under the caret.
            val renames = (event.key == Key.F2 && !event.isShiftPressed) || (event.key == Key.F6 && event.isShiftPressed)
            // Where the host's keymap has the rename, its keys run it there, as rebound.
            if (renames && ditto.ide.code.CodeEditor.RENAME !in editor.keymapCommands && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed && !editor.readOnly) {
                start()
                return true
            }
            return false
        }
        return when (event.key) {
            Key.Enter, Key.NumPadEnter -> {
                commit()
                true
            }
            Key.Escape -> {
                cancel(now)
                true
            }
            else -> false
        }
    }

    /** Puts the old name back at every use here, where they all still have the same name, and ends the rename. */
    private fun cancel(now: Renaming) {
        val uses = starts
        end()
        val words = uses.map { wordFrom(it) ?: return }
        val name = words.first()
        if (words.any { it != name } || name == now.oldName) return
        editor.change(
            EditKind.RENAME,
            uses.map { CodeEditor.Replacement(it, Place(it.line, it.column + name.length), now.oldName) },
            listOf(Selection(uses[primaryUse])),
        )
    }

    /**
     * Ends the rename, renaming the uses in the other files too (as Enter does); a name that is empty or does not begin
     * as a Kotlin name does puts the old one back. Returns the work of renaming the uses in files not open, done once they
     * are written; null where there is none.
     */
    fun commit(): Job? {
        val now = renaming ?: return null
        val newName = currentName()
        if (newName == null || newName.isEmpty() || !(newName.first().isLetter() || newName.first() == '_')) {
            if (newName != null) documents.log.warning("\"$newName\" is not a Kotlin name: ${now.oldName} was not renamed")
            cancel(now)
            return null
        }
        end()
        editor.selectOne(editor.primary.caret)
        if (newName == now.oldName) return null
        val step = "Rename ${now.oldName} to $newName"
        // The name as typed here, a key at a time, one step.
        val here = if (editor.undo.fold(now.depth, step)) editor.undo.nextUndo else null
        val skipped = ArrayList<String>()
        val onDisk = LinkedHashMap<Path, List<IntRange>>()
        val open = renameOpen(documents, now.elsewhere, now.oldName, newName, skipped, onDisk)
        val histories = listOf(SharedStep.History(document.name, editor.undo, here)) + open
        return scope.launch {
            val written = withContext(Dispatchers.IO) { onDisk.mapNotNull { (path, ranges) -> renameOnDisk(documents, path, ranges, now.oldName, newName, skipped) } }
            val changed = open.size + written.size
            // One step in every file it changed, undone from any of them (docs/ux-standards.md U8).
            SharedStep.tie(step, histories, written.map { it.path.fileName.toString() to it }, documents.log::info)
            documents.log.info("Renamed ${now.oldName} to $newName here and in $changed other file${if (changed == 1) "" else "s"}")
            if (skipped.isNotEmpty()) documents.log.warning("Some uses of ${now.oldName} were not renamed, as their files changed since: ${skipped.distinct().joinToString()}")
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
        suspend fun rename(documents: CodeDocuments, document: CodeDocument, offset: Int, newName: String): Renamed {
            val editor = document.editor
            fun not(why: String) = Renamed(why, "", offset, emptyList())
            if (!KOTLIN_NAME.matches(newName)) return not("$newName is not a name Kotlin code can use")
            if (editor.readOnly) return not("${document.name} cannot be changed")
            val text = editor.text
            val revision = editor.revision
            val uses = KotlinColouring.uses(document.file.path, text, offset, documents.kotlinSources, documents.openKotlin())
                ?: return not("it names nothing the game's code declares")
            if (editor.revision != revision) return not("the code changed meanwhile")
            if (uses.name == newName) return Renamed(null, uses.name, offset, emptyList())
            val here = document.file.path
            val ranges = uses.byFile[here].orEmpty()
            val changed = ArrayList<CodeDocument>()
            val histories = ArrayList<SharedStep.History>()
            var at = offset
            if (ranges.isNotEmpty()) {
                // The name asked at, where it is once those before it are renamed, is left selected.
                val asked = ranges.firstOrNull { offset in it.first..it.last + 1 } ?: ranges.first()
                at = asked.first + ranges.count { it.first < asked.first } * (newName.length - uses.name.length)
                val after = StringBuilder(text)
                for (range in ranges.sortedByDescending { it.first }) after.replace(range.first, range.last + 1, newName)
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
            val onDisk = LinkedHashMap<Path, List<IntRange>>()
            val open = renameOpen(documents, uses.byFile - here, uses.name, newName, skipped, onDisk)
            histories += open
            changed += open.map { history -> documents.documents.first { it.editor.undo === history.stack } }
            val written = withContext(Dispatchers.IO) { onDisk.mapNotNull { (path, ranges) -> renameOnDisk(documents, path, ranges, uses.name, newName, skipped) } }
            // One step in every file it changed, undone from any of them (docs/ux-standards.md U8).
            SharedStep.tie("Rename ${uses.name} to $newName", histories, written.map { it.path.fileName.toString() to it }, documents.log::info)
            documents.log.info("Renamed ${uses.name} to $newName in ${changed.size + written.size} file${if (changed.size + written.size == 1) "" else "s"}")
            if (skipped.isNotEmpty()) documents.log.warning("Some uses of ${uses.name} were not renamed, as their files changed since: ${skipped.distinct().joinToString()}")
            return Renamed(null, uses.name, at, changed)
        }

        /**
         * Renames [uses] in the files among them that are open, in their editors, one step to undo in each, giving
         * each document's step; those not open are left in [onDisk], and files whose text is no longer as the uses
         * were found in are named in [skipped].
         */
        private fun renameOpen(
            documents: CodeDocuments, uses: Map<Path, List<IntRange>>, oldName: String, newName: String, skipped: MutableList<String>, onDisk: MutableMap<Path, List<IntRange>>,
        ): List<SharedStep.History> {
            val changed = ArrayList<SharedStep.History>()
            for ((path, ranges) in uses) {
                val open = documents.documents.firstOrNull { it.file.path == path }
                if (open == null) {
                    onDisk[path] = ranges
                    continue
                }
                val target = open.editor
                val text = target.text
                // Only where the old name still stands where it was found.
                val still = ranges.filter { it.last < text.length && text.substring(it.first, it.last + 1) == oldName }
                if (still.size < ranges.size) skipped += path.fileName.toString()
                if (still.isEmpty()) continue
                target.change(EditKind.RENAME, still.map { CodeEditor.Replacement(target.buffer.placeOf(it.first), target.buffer.placeOf(it.last + 1), newName) }, target.selections)
                changed += SharedStep.History(open.name, target.undo)
            }
            return changed
        }

        private val KOTLIN_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

        /**
         * Renames [ranges] (offsets in the text as an editor reads it: `\n` line ends, no byte order mark) of the file at
         * [path], in its own encoding and line ends; what was written, to undo with the rename, where it was.
         */
        private fun renameOnDisk(documents: CodeDocuments, path: Path, ranges: List<IntRange>, oldName: String, newName: String, skipped: MutableList<String>): ModuleChange.Written? {
            val bytes = runCatching { Files.readAllBytes(path) }.getOrNull() ?: return null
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
            if (still.size < ranges.size) synchronized(skipped) { skipped += path.fileName.toString() }
            if (still.isEmpty()) return null
            val renamed = StringBuilder(raw)
            for (range in still.sortedByDescending { it.first }) renamed.replace(toRaw[range.first], toRaw[range.last + 1], newName)
            return ModuleChange.written(documents, path, bytes, read.encoding, renamed.toString(), "Rename {old} to {new}".loc("old" to oldName, "new" to newName))
        }
    }
}
