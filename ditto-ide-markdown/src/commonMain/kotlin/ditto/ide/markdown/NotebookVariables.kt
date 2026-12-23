package ditto.ide.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import ditto.ide.BlockVariable
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.LabelledIconButton
import toolkit.ui.ScrollColumn
import toolkit.ui.Theme

/** Opens the list of what [notebook]'s variables held as their run ended; nothing where a run left none. [closed] once it closes. */
@Composable
internal fun VariablesButton(notebook: Notebook, closed: () -> Unit) {
    if (notebook.variables.isEmpty()) return
    var open by remember(notebook) { mutableStateOf(false) }
    fun close() {
        open = false
        closed()
    }
    Box {
        LabelledIconButton(Icons.Data, "Variables".loc, "What the variables hold after the last run".loc, selected = open) { if (open) close() else open = true }
        if (open) {
            EditorPopup(
                onDismissRequest = ::close, below = true, focusable = true,
                onPreviewKeyEvent = { event -> (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) close() } },
            ) { VariablesList(notebook.variables) }
        }
    }
}

/** Each language's variables, a row for each: its name, its type and what it holds. A language is named where there are more. */
@Composable
private fun VariablesList(variables: Map<String, List<BlockVariable>>) {
    val colors = Theme.colors
    val shape = RoundedCornerShape(8.dp)
    val named = variables.size > 1
    // As tall as its rows, up to 18 of them: the rest scroll.
    val tall = (12 + variables.values.sumOf { it.size + if (named) 1 else 0 } * ROW).coerceAtMost(12 + 18 * ROW)
    ScrollColumn(
        Modifier.width(560.dp).height(tall.dp).background(colors.panelRaised, shape).border(1.dp, colors.borderStrong, shape),
        Modifier.padding(vertical = 6.dp),
    ) {
        for ((language, held) in variables) {
            if (named) Row(Modifier.height(ROW.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(language, style = Theme.type.small, color = colors.textMuted)
            }
            for (variable in held) VariableRow(variable)
        }
    }
}

@Composable
private fun VariableRow(variable: BlockVariable) {
    val colors = Theme.colors
    Row(Modifier.fillMaxWidth().height(ROW.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(variable.name, Modifier.width(130.dp).padding(end = 12.dp), style = Theme.type.mono)
        Label(variable.type, Modifier.width(130.dp).padding(end = 12.dp), style = Theme.type.mono, color = colors.textMuted)
        Label(variable.value, Modifier.weight(1f), style = Theme.type.mono, color = colors.textSecondary)
    }
}

/** The height of a row, in dp. */
private const val ROW = 22
