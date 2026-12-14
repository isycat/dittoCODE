package ditto.ide

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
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
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.ui.DocumentView
import ditto.ide.code.CodeThemes
import ditto.ide.code.Place
import ditto.ide.code.SpellMarks
import ditto.ide.markdown.MarkdownLive
import ditto.ide.markdown.MarkdownView
import ditto.ide.table.DelimitedFormat
import ditto.ide.table.TableState
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.IconButton
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.Theme

/**
 * What the code document's panel gives the views of its document (IDE-137): its keyboard focus, when to take the keys,
 * the keys the document hears first, its spelling and its context menu.
 */
internal class CodePanel(
    val documents: CodeDocuments,
    val document: CodeDocument,
    val focus: FocusRequester,
    val takeKeys: Int,
    val onKey: (KeyEvent) -> Boolean,
    val spelling: SpellMarks,
    val contextMenu: (Place, IntOffset) -> Unit,
)

/** The panel a view of a code document is drawn in. */
internal val LocalCodePanel = staticCompositionLocalOf<CodePanel> { error("a code document's view is drawn in its panel") }

/** A view of a code document, with what dittoCODE's panel asks of it beyond the host's [DocumentView]. */
internal interface CodeDocumentView : DocumentView {
    /** Whether text is found in it with the source's Find (Ctrl+F); a view with a find of its own draws it itself. */
    val findsInSource: Boolean get() = false

    /** The start of the status row while it shows, in place of the caret's line and column; false where it says nothing. */
    @Composable
    fun Status(): Boolean = false
}

/** Markdown edited as it reads: rendered, its markup showing only where the caret is. */
internal class MarkdownLiveView(private val document: CodeDocument) : CodeDocumentView {
    override val name: String get() = "Live".loc
    override val icon get() = Icons.Font
    override val tip: String get() = "Edit it as it reads: rendered, its markup showing only where the caret is".loc
    override val edits: Boolean get() = true

    @Composable
    override fun Content(modifier: Modifier) {
        val panel = LocalCodePanel.current
        val editor = document.editor
        MarkdownLive(
            editor, CodeThemes.current, modifier, base = document.file.parent, onLink = { link -> panel.documents.follow(document, link) },
            focusRequester = panel.focus, takeKeys = panel.takeKeys, onKey = panel.onKey, spelling = panel.spelling, onContextMenu = panel.contextMenu,
            overlay = { layout -> MarkdownBar(panel, layout) },
        )
    }
}

/** Markdown rendered, as VS Code's preview renders it. */
internal class MarkdownPreviewView(private val document: CodeDocument) : CodeDocumentView {
    override val name: String get() = "Preview".loc
    override val icon get() = Icons.Eye
    override val tip: String get() = "See it rendered, as VS Code's preview renders it".loc

    @Composable
    override fun Content(modifier: Modifier) {
        val panel = LocalCodePanel.current
        val editor = document.editor
        // Read the revision so external changes re-render.
        editor.revision
        MarkdownView(editor.text, CodeThemes.current, modifier, base = document.file.parent) { link -> panel.documents.follow(document, link) }
    }
}

/** The bar over a Markdown selection, its keys the keys page's. */
@Composable
internal fun MarkdownBar(panel: CodePanel, layout: ditto.ide.code.CodeLayoutInfo) {
    val document = panel.document
    val keys = panel.documents.host.keys
    ditto.ide.markdown.MarkdownSelectionBar(document.editor, layout, panel.focus, ditto.ide.modules.MarkdownModule.bar(document), { keys?.ofBar(document, it) }) { keys?.of(document, it) }
}

/** A file of delimiter-separated values as a table of cells, seen and edited as one. */
internal class TableDocumentView(private val document: CodeDocument, private val table: TableState) : CodeDocumentView {
    override val name: String get() = "Table".loc
    override val icon get() = Icons.Grid
    override val tip: String get() = "See and edit it as a table of cells".loc
    override val edits: Boolean get() = true

    override fun shown(shown: Boolean) {
        if (shown) {
            table.followCaret()
        } else {
            table.stopEditing(commit = true)
            table.placeCaret()
        }
        document.takeKeyboard()
    }

    @Composable
    override fun Content(modifier: Modifier) {
        val panel = LocalCodePanel.current
        Column(modifier) {
            ditto.ide.table.TableFindBar(table) { panel.focus.requestFocus() }
            ditto.ide.table.TableView(table, CodeThemes.current, Modifier.weight(1f), focusRequester = panel.focus, takeKeys = panel.takeKeys) { event ->
                // Saving is the document's; every other key is the table's, the text's own keys being for its source.
                val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
                if (event.type == KeyEventType.KeyDown && control && !event.isShiftPressed && event.key == Key.S && !document.untitled) {
                    panel.documents.saveSoon(document)
                    true
                } else {
                    false
                }
            }
        }
    }

    @Composable
    override fun RowScope.Tools() {
        val panel = LocalCodePanel.current
        val editor = document.editor
        val work = rememberCoroutineScope()
        Spacer(Modifier.width(12.dp))
        IconButton(Icons.Search, "Find and replace in the cells (Ctrl+F, Ctrl+R)".loc, selected = table.findShown) { table.showFind(!table.findShown) }
        IconButton(Icons.Filter, "Filter the rows by their columns' values".loc, selected = table.filtering) {
            table.filtering = !table.filtering
            if (!table.filtering) table.filters.clear()
        }
        Spacer(Modifier.width(8.dp))
        toolkit.ui.Checkbox(table.header, { table.header = it })
        Spacer(Modifier.width(6.dp))
        Label("First row names the columns".loc, Modifier.clickable { table.header = !table.header }, style = Theme.type.small, color = Theme.colors.textSecondary)
        Spacer(Modifier.width(12.dp))
        IconButton(Icons.Plus, "Add a row below (Alt+Insert)".loc, enabled = !editor.readOnly) { table.addRow(); panel.focus.requestFocus() }
        IconButton(Icons.Trash, "Delete the selected rows (Ctrl+Delete)".loc, enabled = !editor.readOnly) { table.deleteRows(); panel.focus.requestFocus() }
        toolkit.ui.MenuButton(Icons.Grid, "Columns".loc, "Add or delete columns".loc) {
            listOf(
                toolkit.ui.MenuItem("Add a column to the right".loc, shortcut = "Alt+Shift+Insert", enabled = !editor.readOnly) { work.launch { table.addColumn() }; panel.focus.requestFocus() },
                toolkit.ui.MenuItem("Delete the selected columns".loc, shortcut = "Ctrl+Shift+Delete", enabled = !editor.readOnly) { work.launch { table.deleteColumns() }; panel.focus.requestFocus() },
            )
        }
    }

    @Composable
    override fun Status(): Boolean {
        ditto.ide.table.TableStatus(table)
        return true
    }

    companion object {
        /** How the values are separated, chosen at the bar's end whether the table or its source shows. */
        @Composable
        fun RowScope.Separators(table: TableState) {
            Spacer(Modifier.weight(1f))
            toolkit.ui.MenuButton(Icons.Settings, table.format.name, "How the values are separated".loc) {
                DelimitedFormat.CHOICES.map { (format, name) -> toolkit.ui.MenuItem(name, checked = table.format == format) { table.chooseFormat(format) } }
            }
        }
    }
}
