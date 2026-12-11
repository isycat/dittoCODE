package ditto.ide

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeEditor
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.Label
import toolkit.ui.Theme

/**
 * In-place rename, as IntelliJ's Shift+F6, with a language's analysis behind it ([Language]: Kotlin's, Rust's): every
 * use of the name in this file gets a caret and its whole name selected, so what is typed renames them all at once;
 * Enter then renames it everywhere else as the language does, and Esc puts the old name back. The rename ends as Esc
 * does once the carets leave the names (a click elsewhere, an edit that is not the name's).
 */
class InPlaceRename<F : InPlaceRename.Found>(
    private val editor: CodeEditor,
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val scope: CoroutineScope,
    private val language: Language<F>,
) {
    /** What a name stands for, as a language found it: the name, its uses in this file, and how many other files use it. */
    open class Found(val name: String, val here: List<IntRange>, val elsewhere: Int)

    /** A language's part in the rename. */
    interface Language<F : Found> {
        /** The language's name, as a warning says it: "Kotlin". */
        val name: String

        /** What the name at [offset] of [text] stands for; null where it names nothing to rename, which the language said. */
        suspend fun find(text: String, offset: Int): F?

        /** Renames it everywhere else, once the uses here are typed as [rename]'s new name; the work, done once written, null for none. */
        fun apply(rename: Applying<F>): Job?
    }

    /**
     * A rename to apply: what was found, the old and new names, how many steps this file's history held as it began
     * ([depth]: the name typed since then a key at a time) and the step's name. [at] is where the use the rename began at
     * starts; [putBack] puts the old name back at every use here, for a language whose own edits rename it here too.
     */
    class Applying<F : Found>(val found: F, val newName: String, val depth: Int, val at: Place, val putBack: () -> Unit) {
        val oldName: String get() = found.name
        val step: String get() = "Rename $oldName to $newName"
    }

    /** A rename under way: the old name, how many other files use it, and how many steps this file's history held as it began. */
    class Renaming(val oldName: String, val elsewhere: Int, internal val depth: Int)

    var renaming by mutableStateOf<Renaming?>(null)
        private set

    private var found: F? = null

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
                language.find(text, offset)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                // Said as what went wrong, not taken for there being nothing to rename.
                documents.log.error("Finding the uses to rename in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                return@launch
            } ?: return@launch
            if (editor.revision != revision) return@launch
            val ranges = uses.here
            if (ranges.isEmpty()) return@launch
            // The use at the caret is the primary selection, as typing follows it.
            val selections = ranges.map { Selection(editor.buffer.placeOf(it.first), editor.buffer.placeOf(it.last + 1)) }
            val primary = ranges.indexOfFirst { offset in it.first..it.last + 1 }.coerceAtLeast(0)
            starts = selections.map { it.anchor }
            primaryUse = primary
            found = uses
            listening = editor.buffer.listen { change -> starts = starts.map(change::map) }
            editor.select(selections, primary)
            // The edits done from here on, the name typed a key at a time, are the rename's step here as it ends.
            renaming = Renaming(uses.name, uses.elsewhere, editor.undo.history.size)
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
            if (renames && CodeEditor.RENAME !in editor.keymapCommands && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed && !editor.readOnly) {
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
        putBack(uses, now.oldName)
    }

    // The old name back at each of [uses], where they all have one name that is not it.
    private fun putBack(uses: List<Place>, oldName: String) {
        val words = uses.map { wordFrom(it) ?: return }
        val name = words.first()
        if (words.any { it != name } || name == oldName) return
        editor.change(
            EditKind.RENAME,
            uses.map { CodeEditor.Replacement(it, Place(it.line, it.column + name.length), oldName) },
            listOf(Selection(uses[primaryUse])),
        )
    }

    /**
     * Ends the rename, renaming it everywhere else too (as Enter does); a name that is empty or does not begin as a name
     * does puts the old one back. Returns the work of renaming it elsewhere, done once written; null where there is none.
     */
    fun commit(): Job? {
        val now = renaming ?: return null
        val uses = found ?: return null
        val newName = currentName()
        if (newName == null || newName.isEmpty() || !(newName.first().isLetter() || newName.first() == '_')) {
            if (newName != null) documents.log.warning("\"$newName\" is not a ${language.name} name: ${now.oldName} was not renamed")
            cancel(now)
            return null
        }
        val at = starts
        end()
        editor.selectOne(editor.primary.caret)
        if (newName == now.oldName) return null
        return language.apply(Applying(uses, newName, now.depth, at[primaryUse]) { putBack(at, now.oldName) })
    }

    /** What the status bar says while renaming: what Enter and Esc do. */
    @Composable
    fun Status() {
        val renaming = renaming ?: return
        Spacer(Modifier.width(10.dp))
        val others = renaming.elsewhere
        Label(
            if (others == 0) "Renaming {name}: Enter renames it in this file, Esc here only".loc("name" to renaming.oldName)
            else "Renaming {name}: Enter renames it in {count} other file too, Esc here only".loc(others, "Renaming {name}: Enter renames it in {count} other files too, Esc here only", "name" to renaming.oldName),
            style = Theme.type.small, color = Theme.colors.textSecondary,
        )
    }
}
