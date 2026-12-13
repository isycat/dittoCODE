package ditto.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import ditto.ide.code.kotlin.KotlinExtractCandidate
import ditto.ide.code.kotlin.KotlinExtracted
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinAnalyses
import toolkit.text.loc
import toolkit.ui.EditorPopup

/**
 * Extract function for Kotlin, as IntelliJ's Ctrl+Alt+M ([KotlinExtractFunction]): with nothing selected, the
 * expressions round the caret are listed to choose from; then, where the function can go in more than one place (a
 * top-level class's body or the file), where to put it. The item chosen (↑↓, or under the pointer) is marked in the text
 * as it would be taken. What the function would break (IntelliJ's conflicts: a name it no longer sees, a declaration
 * it may not) is listed before anything changes, to extract anyway or not. The function is made as one undo step,
 * worked out off the interface's thread; its name is then typed in place, in the declaration and the call at once, the
 * names suggested listed under it (↑↓ then Enter take one), and Enter or Esc otherwise keeps the name as it stands.
 */
class KotlinExtractFunctionUi(
    private val analyses: KotlinAnalyses, private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope,
) {
    /** Whether another of the editor's lists or modes holds the keys (completion or the intentions open, a rename or an introduction under way). */
    var busy: () -> Boolean = { false }

    private val list = RefactoringChoice(editor)

    /** The list open, if one is. */
    val choice: RefactoringChoice.Choice? get() = list.choice

    /** The function's name being typed in place: the names suggested, the one [chosen] in their list (-1 till ↑↓ choose one). */
    class Naming internal constructor(val suggestions: List<String>, val chosen: Int) {
        internal fun copy(chosen: Int) = Naming(suggestions, chosen)
    }

    var naming by mutableStateOf<Naming?>(null)
        private set

    /** Whether a list or a name being typed holds the keys, or what to list or extract is being worked out. */
    val active: Boolean get() = choice != null || naming != null || work?.isActive == true

    private var work by mutableStateOf<Job?>(null)

    // Where the name begins in the declaration and in each call, moved with every edit while it is typed.
    private var starts: List<Place> = emptyList()
    private var listening: AutoCloseable? = null

    /**
     * Starts extracting the selection, or an expression round the caret where nothing is selected; returns the work of
     * finding what can be, done once a list is open or the function made; null where it cannot start (the text
     * read-only, several carets, another list open).
     */
    fun start(): Job? {
        if (editor.readOnly || editor.selections.size != 1 || active || busy()) return null
        val primary = editor.primary
        val from = editor.buffer.offsetOf(primary.start)
        val to = editor.buffer.offsetOf(primary.end)
        val text = editor.text
        val revision = editor.revision
        return scope.launch {
            val found = try {
                analyses.extractCandidates(document.file.text, text, from, to, documents.sourceDirectory?.text, documents.openKotlinTexts())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                documents.log.error("Working out what to extract in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                return@launch
            }
            if (editor.revision != revision) return@launch
            val candidates = found.candidates
            if (candidates.isEmpty()) {
                editor.hint = "Cannot extract a function: ${found.why?.replaceFirstChar { it.lowercase() } ?: "nothing here can be"}"
                return@launch
            }
            val at = editor.primary.caret
            if (candidates.size == 1) chooseTarget(candidates.single(), text, revision, at)
            else offer("Expressions".loc, candidates.map { it.label }, candidates.map { listOf(it.range) }, at, revision) { chooseTarget(candidates[it], text, revision, at) }
        }.also { work = it }
    }

    private fun chooseTarget(candidate: KotlinExtractCandidate, text: String, revision: Long, at: Place) {
        if (candidate.targets.size <= 1) return extract(candidate, 0, text, revision, at)
        offer("Extract into".loc, candidate.targets, candidate.targets.map { listOf(candidate.range) }, at, revision) { extract(candidate, it, text, revision, at) }
    }

    /** Opens a list of [items], the [chosen] one's [previews] marked. */
    private fun offer(
        title: String, items: List<String>, previews: List<List<IntRange>>, at: Place, revision: Long, chosen: Int = 0, notes: List<String> = emptyList(), pick: (Int) -> Unit,
    ) = list.offer(title, items, previews, at, revision, chosen, notes, pick)


    fun pick(index: Int) = list.pick(index)

    /** Closes the list open, its marks with it. */
    fun close() = list.close()

    private fun extract(candidate: KotlinExtractCandidate, target: Int, text: String, revision: Long, at: Place) {
        work = scope.launch {
            val made = try {
                analyses.extractFunction(document.file.text, text, candidate.range, target, documents.sourceDirectory?.text, documents.openKotlinTexts())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                documents.log.error("Extracting a function in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                return@launch
            }
            if (editor.revision != revision) return@launch
            val extracted = made.extracted ?: run {
                editor.hint = "Cannot extract a function: ${made.why?.replaceFirstChar { it.lowercase() } ?: "it could not be worked out"}"
                return@launch
            }
            if (made.conflicts.isEmpty()) return@launch apply(extracted, text)
            // IntelliJ's conflicts dialog: what it breaks, to extract anyway or not.
            offer(
                "Problems found".loc, listOf("Extract anyway".loc, "Cancel".loc), listOf(listOf(candidate.range), emptyList()), at, revision, chosen = 1, notes = made.conflicts,
            ) { if (it == 0) apply(extracted, text) }
        }
    }

    /** Makes the function [extracted] from [text] as one undo step, then has its name typed in place. */
    private fun apply(extracted: KotlinExtracted, text: String) {
        if (editor.text != text) return
        val buffer = editor.buffer
        val applied = editor.change(
            EditKind.INTENTION,
            extracted.change.edits.map { CodeEditor.Replacement(buffer.placeOf(it.start), buffer.placeOf(it.end), it.text) },
            listOf(Selection(editor.primary.caret)),
            title = "Extract function {name}".loc("name" to extracted.name),
        )
        if (!applied) return
        val ranges = listOf(extracted.declared) + extracted.calls
        starts = ranges.map { buffer.placeOf(it.first) }
        listening?.close()
        listening = buffer.listen { change -> starts = starts.map(change::map) }
        editor.select(ranges.map { Selection(buffer.placeOf(it.first), buffer.placeOf(it.last + 1)) }, primary = ranges.lastIndex)
        editor.reveal()
        naming = Naming(extracted.suggestions, -1)
    }

    /** The name the declaration and the calls now have, while every caret stands on one of them; null once they do not. */
    private fun currentName(): String? {
        val words = starts.map { wordFrom(it) ?: return null }
        val name = words.first()
        if (words.any { it != name } || editor.selections.size != starts.size) return null
        fun onName(place: Place) = starts.any { it.line == place.line && place.column in it.column..it.column + name.length }
        return name.takeIf { editor.selections.all { onName(it.anchor) && onName(it.caret) } }
    }

    private fun wordFrom(place: Place): String? {
        if (place.line >= editor.buffer.lineCount) return null
        val line = editor.buffer.line(place.line)
        if (place.column > line.length) return null
        var to = place.column
        while (to < line.length && (line[to].isLetterOrDigit() || line[to] == '_')) to++
        return line.substring(place.column, to)
    }

    /** Writes [name] in place of the function's name everywhere it is, as the step typing it would be, the whole name left selected at each. */
    private fun write(name: String) {
        val current = currentName() ?: return
        if (name == current) return
        val delta = name.length - current.length
        val moved = starts.map { start -> Place(start.line, start.column + starts.count { it.line == start.line && it.column < start.column } * delta) }
        editor.change(
            EditKind.RENAME,
            starts.map { CodeEditor.Replacement(it, Place(it.line, it.column + current.length), name) },
            moved.map { Selection(it, Place(it.line, it.column + name.length)) },
        )
    }

    /** Ends whatever is under way: the list closed, the name kept as it stands, the work cancelled. Another refactoring starting, or the tab closing, ends it. */
    fun finish() {
        work?.cancel()
        close()
        if (naming != null) endNaming()
    }

    /** Ends typing the name, the carets left as they are but the one in the call: the name stays as it stands. */
    private fun endNaming(keepCaret: Boolean = true) {
        naming = null
        listening?.close()
        listening = null
        if (keepCaret && editor.selections.size > 1) editor.selectOne(editor.primary.caret)
    }

    /** Follows the carets: typing the name ends once they leave it; a list closes once the text or the caret moves. */
    suspend fun follow() {
        snapshotFlow { editor.selections to editor.revision }.collect { (_, revision) ->
            list.followed(revision)
            if (naming != null && currentName() == null) endNaming(keepCaret = false)
        }
    }

    /** While a list is open, ↑↓ choose, Enter takes, Esc closes; while the name is typed, ↑↓ choose a name suggested, Enter takes it (or keeps the name typed), Esc keeps the name. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val plain = !event.isAltPressed && !event.isCtrlPressed && !event.isShiftPressed && !event.isMetaPressed
        if (list.choice != null) return list.key(event)
        naming?.let { now ->
            when (event.key) {
                Key.DirectionDown, Key.DirectionUp -> {
                    if (now.suggestions.size <= 1) return false
                    val next = if (now.chosen < 0) (if (event.key == Key.DirectionDown) 0 else now.suggestions.size - 1)
                        else (now.chosen + if (event.key == Key.DirectionDown) 1 else -1).mod(now.suggestions.size)
                    naming = now.copy(chosen = next)
                    return true
                }
                Key.Enter, Key.NumPadEnter, Key.Tab -> {
                    if (!plain) return false
                    now.suggestions.getOrNull(now.chosen)?.let(::write)
                    endNaming()
                    return true
                }
                Key.F2, Key.F6 -> {
                    endNaming()
                    return false
                }
                Key.Escape -> {
                    endNaming()
                    return true
                }
            }
            return false
        }
        // Ctrl+Alt+M (Cmd+Alt+M on macOS), IntelliJ's, where the host's keymap does not have the command.
        val chord = event.key == Key.M && event.isAltPressed && !event.isShiftPressed && (event.isCtrlPressed != event.isMetaPressed)
        if (!chord || CodeEditor.EXTRACT_FUNCTION in editor.keymapCommands) return false
        start()
        return true
    }

    /** Takes the name suggested at [index] (a click on the list). */
    fun choose(index: Int) {
        val now = naming ?: return
        now.suggestions.getOrNull(index)?.let(::write)
        endNaming()
    }

    /** The list open, or the names suggested while the name is typed, under the line it is for; a list closes once that line scrolls out of sight. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        if (list.Popup(layout)) return
        val now = naming ?: return
        if (now.suggestions.size <= 1) return
        // Under the call, where the caret is.
        val at = starts.lastOrNull() ?: return
        val under = layout.caretRect(at)
        if (under.bottom < 0f || under.top > layout.visibleHeight) return
        EditorPopup(offset = IntOffset(under.left.toInt(), (under.bottom + 2).toInt())) {
            ChoiceList(null, now.suggestions, now.chosen, onHover = {}, onPick = ::choose)
        }
    }
}
