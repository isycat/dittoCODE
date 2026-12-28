package ditto.ide.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.FloatingContent
import com.isycat.compose.ditto.Menu
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.ScrollColumn
import com.isycat.compose.ditto.Text
import com.isycat.compose.ditto.floating
import ditto.ide.BlockVariable
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DittoParts
import ditto.ide.DocumentBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import toolkit.text.loc
import toolkit.ui.EditorPopup

/**
 * What floats over a document of which a block ran: its variables, where its last run left any, Export, and Run all,
 * where it has blocks that can run; Stop while they do. [done] once one is pressed, or a popup closes.
 */
@Composable
internal fun RunBar(notebook: Notebook, document: CodeDocument? = null, documents: CodeDocuments? = null, done: () -> Unit) {
    var runs by remember(notebook) { mutableStateOf(true) }
    // Its text is read away from the interface's thread, and only the newest where it changes faster.
    LaunchedEffect(notebook) {
        snapshotFlow { notebook.editor.revision }.conflate().collect {
            val text = notebook.editor.text
            runs = withContext(Dispatchers.Default) { Notebook.fences(text).isNotEmpty() }
        }
    }
    val running = notebook.running
    if (!runs && !running && notebook.variables.isEmpty()) return
    DocumentBar {
        VariablesButton(notebook, done)
        if (document != null && documents != null) ExportButton(notebook, document, documents, done)
        if (running) Button("Stop".loc, { notebook.stop(); done() }, kind = ButtonKind.Run, icon = DittoIcons.Stop)
        else if (runs) Button("Run all".loc, { notebook.run(null); done() }, kind = ButtonKind.Run, icon = DittoIcons.PlayArrow)
    }
}

/** Exports the notebook as standalone HTML, clean Markdown without outputs, or a language script (IDE-163). */
@Composable
private fun ExportButton(notebook: Notebook, document: CodeDocument, documents: CodeDocuments, closed: () -> Unit) {
    var open by remember(notebook) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun close() {
        open = false
        closed()
    }
    fun runExport(kind: NotebookExport.Kind) {
        close()
        scope.launch { NotebookExport.export(document, documents, kind) }
    }
    Box {
        Button("Export".loc, { if (open) close() else open = true }, kind = ButtonKind.Text, icon = EXPORT_ICON)
        if (open) {
            val languages = remember(notebook.editor.revision) { notebook.languages() }
            Menu(::close, least = 220.dp) {
                buildList {
                    add(MenuItem("HTML (.html)".loc, null, "", false) { runExport(NotebookExport.Kind.Html) })
                    add(MenuItem("Markdown without outputs (.md)".loc, null, "", false) { runExport(NotebookExport.Kind.CleanMarkdown) })
                    for (lang in languages) {
                        val ext = NotebookExport.extensionOf(lang)
                        add(MenuItem("{language} script (.{ext})".loc("language" to lang, "ext" to ext), DittoIcons.Code, "", false) {
                            runExport(NotebookExport.Kind.Script(lang))
                        })
                    }
                }
            }
        }
    }
}

/** Opens the list of what [notebook]'s variables held as their run ended; nothing where a run left none. [closed] once it closes. */
@Composable
private fun VariablesButton(notebook: Notebook, closed: () -> Unit) {
    if (notebook.variables.isEmpty()) return
    var open by remember(notebook) { mutableStateOf(false) }
    fun close() {
        open = false
        closed()
    }
    Box {
        Button("Variables".loc, { if (open) close() else open = true }, kind = ButtonKind.Text, icon = DATA_OBJECT)
        if (open) {
            EditorPopup(
                onDismissRequest = ::close, below = true, focusable = true,
                onPreviewKeyEvent = { event -> (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) close() } },
            ) { DittoParts { VariablesList(notebook.variables) } }
        }
    }
}

/** Each language's variables, a piece for each: its name, its type and what it holds. A language is named where there are more. */
@Composable
private fun VariablesList(variables: Map<String, List<BlockVariable>>) {
    val named = variables.size > 1
    // Clear of the popup's edges, which cut its line and its shadow.
    Box(Modifier.padding(8.dp).floating(Floating.Menu).width(560.dp).heightIn(max = 480.dp)) {
        FloatingContent {
            ScrollColumn(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(4.dp), Arrangement.spacedBy(2.dp)) {
                    for ((language, held) in variables) {
                        if (named) Text(language, Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp), Ditto.type.caption, Ditto.colors.onSurfaceVariant)
                        held.forEachIndexed { at, variable -> VariableRow(variable, first = at == 0, last = at == held.lastIndex) }
                    }
                }
            }
        }
    }
}

@Composable
private fun VariableRow(variable: BlockVariable, first: Boolean, last: Boolean) {
    val top = if (first) 12.dp else 4.dp
    val foot = if (last) 12.dp else 4.dp
    val mono = Ditto.type.small.copy(fontFamily = Ditto.type.fonts.mono)
    Row(
        Modifier.fillMaxWidth().height(36.dp).background(Ditto.raised, RoundedCornerShape(top, top, foot, foot)).padding(horizontal = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Text(variable.name, Modifier.width(118.dp), mono)
        Text(variable.type, Modifier.width(118.dp), mono, Ditto.colors.onSurfaceVariant)
        Text(variable.value, Modifier.weight(1f), mono)
    }
}

/** Material Symbols' data_object and ios_share/export (rounded, weight 400; Apache License 2.0), as [DittoIcons] has its own. */
private val DATA_OBJECT by lazy { DittoIcons.symbol("M600-160q-12.75 0-21.37-8.68-8.63-8.67-8.63-21.5 0-12.82 8.63-21.32 8.62-8.5 21.37-8.5h90q21.25 0 35.63-14.38Q740-248.75 740-270v-100q0-37 22.5-66t57.5-40v-8q-35-10-57.5-39.5T740-590v-100q0-21.25-14.37-35.63Q711.25-740 690-740h-90q-12.75 0-21.37-8.68-8.63-8.67-8.63-21.5 0-12.82 8.63-21.32 8.62-8.5 21.37-8.5h90q45.83 0 77.92 32.08Q800-735.83 800-690v100q0 21.25 14.38 35.62Q828.75-540 850-540q12.75 0 21.38 8.65 8.62 8.64 8.62 21.42v60.15q0 12.78-8.62 21.28-8.63 8.5-21.38 8.5-21.25 0-35.62 14.37Q800-391.25 800-370v100q0 45.83-32.08 77.92Q735.83-160 690-160h-90Zm-330 0q-45.83 0-77.92-32.08Q160-224.17 160-270v-100q0-21.25-14.37-35.63Q131.25-420 110-420q-12.75 0-21.37-8.65Q80-437.29 80-450.07v-60.15q0-12.78 8.63-21.28Q97.25-540 110-540q21.25 0 35.63-14.38Q160-568.75 160-590v-100q0-45.83 32.08-77.92Q224.17-800 270-800h90q12.75 0 21.38 8.68 8.62 8.67 8.62 21.5 0 12.82-8.62 21.32-8.63 8.5-21.38 8.5h-90q-21.25 0-35.62 14.37Q220-711.25 220-690v100q0 37-22.5 66.5T140-484v8q35 11 57.5 40t22.5 66v100q0 21.25 14.38 35.62Q248.75-220 270-220h90q12.75 0 21.38 8.68 8.62 8.67 8.62 21.5 0 12.82-8.62 21.32-8.63 8.5-21.38 8.5h-90Z") }
private val EXPORT_ICON by lazy { DittoIcons.symbol("M480-320q-13 0-21.5-8.5T450-350v-338l-97 97q-9 9-21 9t-21-9q-9-9-9-21.5t9-21.5l148-148q9-9 21-9t21 9l148 148q9 9 9 21.5t-9 21.5q-9 9-21.5 9t-21.5-9l-96-97v338q0 13-8.5 21.5T480-320ZM220-160q-24 0-42-18t-18-42v-120q0-13 8.5-21.5T190-370q13 0 21.5 8.5T220-340v120h520v-120q0-13 8.5-21.5T770-370q13 0 21.5 8.5T800-340v120q0 24-18 42t-42 18H220Z") }
