package ditto.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.Place
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.Metrics
import toolkit.ui.Theme
import toolkit.ui.rememberHover

/** How many completion offers show at once. */
const val COMPLETION_ROWS = 10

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
 * The popup of a completion under the word starting at [starts], with its [list]; null while its offers are found.
 * Compose draws a popup only from its second frame: opened empty as the offers are asked for, it shows them in the frame
 * they come.
 */
@Composable
internal fun CompletionPopup(layout: CodeLayoutInfo, starts: Place, list: (@Composable () -> Unit)?) {
    val under = layout.caretRect(starts)
    EditorPopup(offset = IntOffset(under.left.toInt(), (under.bottom + 2).toInt())) { list?.invoke() }
}

/** The completion list, [chosen] marked, scrolled to keep it in sight; a click takes an offer. */
@Composable
fun CompletionList(items: List<CompletionItem>, chosen: Int, onAccept: (Int) -> Unit) {
    val colors = Theme.colors
    val first = (chosen - COMPLETION_ROWS + 1).coerceAtLeast(0)
    Column(
        Modifier.width(460.dp).clip(RoundedCornerShape(Metrics.radius)).background(colors.panelRaised)
            .border(1.dp, colors.borderStrong, RoundedCornerShape(Metrics.radius))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press || event.type == PointerEventType.Release) {
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            }
            .padding(vertical = 3.dp),
    ) {
        for ((index, item) in items.withIndex().drop(first).take(COMPLETION_ROWS)) {
            val hover = rememberHover()
            Row(
                Modifier.fillMaxWidth().height(22.dp)
                    .background(if (index == chosen) colors.selection else if (hover.hovered) colors.hover else Color.Transparent)
                    .hoverable(hover.source)
                    .pointerInput(index, item) {
                        awaitPointerEventScope {
                            var downAt: Offset? = null
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue
                                when (event.type) {
                                    PointerEventType.Press -> {
                                        downAt = change.position
                                        change.consume()
                                    }
                                    PointerEventType.Release -> {
                                        val start = downAt
                                        downAt = null
                                        change.consume()
                                        if (start != null && (change.position - start).getDistance() < 20f * density) {
                                            onAccept(index)
                                        }
                                    }
                                    PointerEventType.Exit -> if (!change.pressed) downAt = null
                                }
                            }
                        }
                    }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(item.tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    Label(item.mark, style = Theme.type.small, color = item.tint)
                }
                Spacer(Modifier.width(8.dp))
                Label(item.text, style = Theme.type.mono, color = colors.text)
                Spacer(Modifier.width(12.dp))
                Label(item.detail, Modifier.weight(1f), style = Theme.type.small, color = colors.textMuted, maxLines = 1)
            }
        }
        if (items.size > COMPLETION_ROWS) {
            Label(
                "{at} of {count}  ·  ↑↓ to choose, Enter or Tab to complete, Esc to close".loc("at" to chosen + 1, "count" to items.size),
                Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = Theme.type.small, color = colors.textMuted,
            )
        }
    }
}
