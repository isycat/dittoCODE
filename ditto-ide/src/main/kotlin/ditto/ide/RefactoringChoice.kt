package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.unit.IntOffset
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.FoundMatches
import ditto.ide.code.Place
import toolkit.ui.EditorPopup

/**
 * The list a refactoring asks from, under the caret (IntelliJ's dialogs, in the editor): its items, the one chosen
 * (↑↓, or under the pointer) marked in the text as what it would change, as found text is marked; Enter takes it, Esc
 * closes it, and it closes once the text or the caret moves.
 */
class RefactoringChoice(private val editor: CodeEditor) {
    /**
     * A list to choose from, under [at] in the text at [revision]: its [items] under [title] and [notes], the one
     * [chosen], and what each stands for in the text ([previews], marked while it is chosen).
     */
    class Choice internal constructor(
        val title: String, val items: List<String>, val chosen: Int, val at: Place, val revision: Long,
        internal val previews: List<List<IntRange>>, internal val notes: List<String>, internal val pick: (Int) -> Unit,
    ) {
        internal fun moved(to: Int) = Choice(title, items, to, at, revision, previews, notes, pick)
    }

    var choice by mutableStateOf<Choice?>(null)
        private set

    /** Opens a list of [items], the [chosen] one's [previews] marked; [pick] takes the one picked. */
    fun offer(
        title: String, items: List<String>, previews: List<List<IntRange>>, at: Place, revision: Long, chosen: Int = 0, notes: List<String> = emptyList(), pick: (Int) -> Unit,
    ) {
        choice = Choice(title, items, chosen, at, revision, previews, notes, pick)
        preview()
    }

    // The marks the list shows in the find bar's way, and the find bar's own, kept to show again.
    private var shown: FoundMatches? = null
    private var foundBefore: FoundMatches? = null

    /** Marks what the item chosen stands for, as found text is marked, until the list closes. */
    private fun preview() {
        val now = choice ?: return
        val ranges = now.previews.getOrNull(now.chosen).orEmpty()
        val marks = FoundMatches(IntArray(ranges.size) { ranges[it].first }, IntArray(ranges.size) { ranges[it].last + 1 }, -1, now.revision)
        if (shown == null) foundBefore = editor.found
        shown = marks
        editor.showFound(marks)
    }

    /** Takes the item [index] of the list open. */
    fun pick(index: Int) {
        val now = choice ?: return
        close()
        if (editor.revision == now.revision) now.pick(index)
    }

    /** Closes the list open, its marks with it. */
    fun close() {
        if (choice == null) return
        choice = null
        if (shown != null && editor.found === shown) editor.showFound(foundBefore?.takeIf { it.revision == editor.revision })
        shown = null
        foundBefore = null
    }

    /** Closes the list once the text or the caret moves. */
    fun followed(revision: Long) {
        val now = choice ?: return
        val selections = editor.selections
        if (now.revision != revision || selections.size != 1 || selections.first().caret != now.at && selections.first().anchor != now.at) close()
    }

    /** While the list is open: ↑↓ choose, Enter takes, Esc closes; whether it took [event] (a key down). */
    fun key(event: KeyEvent): Boolean {
        val now = choice ?: return false
        val plain = !event.isAltPressed && !event.isCtrlPressed && !event.isShiftPressed && !event.isMetaPressed
        when (event.key) {
            Key.DirectionDown, Key.DirectionUp -> {
                choice = now.moved((now.chosen + if (event.key == Key.DirectionDown) 1 else -1).mod(now.items.size))
                preview()
                return true
            }
            Key.Enter, Key.NumPadEnter -> {
                if (plain) pick(now.chosen)
                return true
            }
            Key.Escape -> {
                close()
                return true
            }
        }
        return false
    }

    /** The list open, under the line it is for; it closes once that line scrolls out of sight. Whether one is open. */
    @Composable
    fun Popup(layout: CodeLayoutInfo): Boolean {
        val now = choice ?: return false
        val under = layout.caretRect(now.at)
        if (under.bottom < 0f || under.top > layout.visibleHeight) {
            androidx.compose.runtime.SideEffect { close() }
            return true
        }
        EditorPopup(offset = IntOffset(under.left.toInt(), (under.bottom + 2).toInt())) {
            ChoiceList(now.title, now.items, now.chosen, onHover = { if (it != now.chosen) { choice = now.moved(it); preview() } }, onPick = ::pick, notes = now.notes)
        }
        return true
    }
}
