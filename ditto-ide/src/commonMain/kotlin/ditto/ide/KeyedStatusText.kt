package ditto.ide

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Keycaps
import toolkit.ui.Label
import toolkit.ui.Theme

/** Part of a word of a line that names keys: words, or the keys of a shortcut held together. */
internal sealed interface KeyedPart {
    data class Words(val text: String) : KeyedPart
    data class Keys(val keys: List<String>) : KeyedPart
}

private val KEYS = Regex("""\[([^\[\]]+)]""")

/** [text]'s words, where a shortcut is written in brackets, as `[Shift+Tab]`; what touches it stays in its word. */
internal fun keyedWords(text: String): List<List<KeyedPart>> = text.split(' ').filter { it.isNotEmpty() }.map { word ->
    buildList {
        var from = 0
        for (match in KEYS.findAll(word)) {
            if (match.range.first > from) add(KeyedPart.Words(word.substring(from, match.range.first)))
            add(KeyedPart.Keys(match.groupValues[1].split('+')))
            from = match.range.last + 1
        }
        if (from < word.length) add(KeyedPart.Words(word.substring(from)))
    }
}

/** Whether a status is one line, as a program's own status line is ([DocumentStatus]): what has no room in it is cut. */
internal val LocalStatusOneLine = staticCompositionLocalOf { false }

/**
 * A [StatusText] whose keys, written in brackets, show as keycaps. It is as high as one of words alone, the caps reaching
 * out of it above and below, so that naming something moves nothing round it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyedStatusText(text: String) {
    val words = remember(text) { keyedWords(text) }
    val read = remember(text) { AnnotatedString(KEYS.replace(text) { it.groupValues[1] }) }
    DittoParts {
        FlowRow(
            Modifier.padding(horizontal = 5.dp, vertical = 1.dp).clearAndSetSemantics { this.text = read },
            Arrangement.spacedBy(4.dp), Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
            maxLines = if (LocalStatusOneLine.current) 1 else Int.MAX_VALUE,
        ) {
            for (word in words) Row(verticalAlignment = Alignment.CenterVertically) {
                for (part in word) when (part) {
                    is KeyedPart.Words -> Label(part.text, style = Theme.type.small, color = Theme.colors.textSecondary)
                    is KeyedPart.Keys -> Keycaps(part.keys, Modifier.takingNoHeight())
                }
            }
        }
    }
}

/** Drawn about the middle of a place with no height. */
private fun Modifier.takingNoHeight() = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(placeable.width, 0) { placeable.place(0, -placeable.height / 2) }
}
