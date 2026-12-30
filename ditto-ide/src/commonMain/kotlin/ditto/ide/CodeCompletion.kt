package ditto.ide

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.Place
import toolkit.text.loc
import toolkit.ui.EditorPopup
import com.isycat.compose.ditto.Suggestion
import com.isycat.compose.ditto.SuggestionList
import kotlin.math.roundToInt

/** How many completion offers show at once, and how many Page Up and Page Down pass. */
const val COMPLETION_ROWS = 12

/** One completion offer as the list shows it: its [text], a one-letter [mark] of its kind in [tint], and a [detail]. */
class CompletionItem(val text: String, val mark: String, val tint: Color, val detail: String)

/** Whether a completion's offers are being found, and where the word they are for starts: its popup opens as they are asked for ([CompletionPopup]). */
internal class OffersAwaited {
    private class Ask(val starts: Place)

    private var ask by mutableStateOf<Ask?>(null)

    /** Where the word starts whose offers are being found; null where none are. */
    val starts: Place? get() = ask?.starts

    /** Finds and shows the offers for the word at [starts] by [find], awaited until it is done or a later one is. */
    suspend fun during(starts: Place, find: suspend () -> Unit) {
        val mine = Ask(starts)
        ask = mine
        try {
            find()
        } finally {
            if (ask === mine) ask = null
        }
    }
}

/**
 * The popup of a completion under the word starting at [starts], or over it where the window has no room below, with its
 * [list]; null while its offers are found.
 * Compose draws a popup only from its second frame: opened empty as the offers are asked for, it shows them in the frame
 * they come.
 */
@Composable
internal fun CompletionPopup(layout: CodeLayoutInfo, starts: Place, list: (@Composable () -> Unit)?) = PopupAt(layout, starts) { list?.invoke() }

/** A popup of [content] a little under the character at [place], its line never covered: over it where the window has no room below. */
@Composable
internal fun PopupAt(layout: CodeLayoutInfo, place: Place, content: @Composable () -> Unit) {
    val line = layout.caretRect(place)
    val clear = with(LocalDensity.current) { 2.dp.roundToPx() }
    // What the popup is anchored to: the caret there and the little clear of it, above and below.
    Box(
        Modifier.layout { measurable, _ ->
            val anchor = measurable.measure(Constraints.fixed(1, line.height.roundToInt() + clear * 2))
            layout(0, 0) { anchor.place(line.left.roundToInt(), line.top.roundToInt() - clear) }
        },
    ) { EditorPopup(below = true, content = content) }
}

/** The completion list, [chosen] lit, scrolled to keep it in sight; a press takes an offer and leaves the keyboard. */
@Composable
fun CompletionList(items: List<CompletionItem>, chosen: Int, onAccept: (Int) -> Unit) = CompletionList(items, chosen, "", onAccept)

/** The completion list with the letters of what is [typed] so far marked in each offer. */
@Composable
fun CompletionList(items: List<CompletionItem>, chosen: Int, typed: String, onAccept: (Int) -> Unit) = CompletionList(
    items, chosen, typed, 460.dp, COMPLETION_ROWS,
    if (items.size > COMPLETION_ROWS) "{at} of {count}  ·  ↑↓ to choose, Enter or Tab to complete, Esc to close".loc("at" to chosen + 1, "count" to items.size) else "", onAccept,
)

/** The completion list [width] wide with [rows] at most in sight, [foot] a line under them. */
@Composable
internal fun CompletionList(items: List<CompletionItem>, chosen: Int, typed: String, width: Dp, rows: Int, foot: String, onAccept: (Int) -> Unit) {
    // Read by the list alone: a letter or an arrow composes it again, and not the parts' theme round it.
    val offers = rememberUpdatedState(remember(items) { Offers(items) })
    val lit = rememberUpdatedState(chosen)
    val word = rememberUpdatedState(typed)
    val under = rememberUpdatedState(foot)
    val accept = rememberUpdatedState(onAccept)
    DittoParts { SuggestionList(offers.value, lit.value, { accept.value(it) }, width = width, most = rows, typed = word.value, code = true, foot = under.value, footKeys = FOOT_KEYS) }
}

/** What of a completion list's foot is drawn as keycaps. */
private val FOOT_KEYS = listOf("↑↓", "Enter", "Tab", "Esc")

/** [items] as the shared list has them, each made as it is first shown, as a letter typed may bring thousands, and then kept: the list draws only a row whose offer is another one again. */
internal class Offers(private val items: List<CompletionItem>) : AbstractList<Suggestion>() {
    private val made = arrayOfNulls<Suggestion>(items.size)
    override val size: Int get() = items.size
    override fun get(index: Int): Suggestion = made[index] ?: items[index].let { Suggestion(it.text, it.detail, iconColor = it.tint, mark = it.mark) }.also { made[index] = it }
}

/** What is typed so far of the word starting at [starts], which a completion's list marks in its offers. */
internal fun CodeEditor.typedFrom(starts: Place): String {
    val caret = primary.caret
    return if (caret.line == starts.line && caret.column > starts.column) buffer.text(starts, caret) else ""
}
