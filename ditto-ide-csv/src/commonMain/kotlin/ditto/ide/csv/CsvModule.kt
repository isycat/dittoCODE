package ditto.ide.csv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentView
import ditto.ide.LocalCodePanel
import ditto.ide.DocumentData
import ditto.ide.LanguageModule
import ditto.ide.LanguageSetting
import toolkit.text.SourceText
import androidx.compose.ui.graphics.vector.ImageVector
import ditto.ide.code.CodeThemes
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.IconButton
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.Theme

/** Comma- and tab-separated values, seen and edited as a table by default. */
object CsvModule : LanguageModule(DelimitedLanguage.CSV, DelimitedLanguage.TSV) {
    override val name: SourceText get() = "CSV and TSV"
    override val icon: ImageVector get() = Icons.Grid

    /** How a file of values shows as it opens: as a table, or as its text. */
    val OPENS_AS_TABLE = LanguageSetting.Toggle(
        "ide-csv-opens-as-table", "Opens as a table", "A CSV or TSV file shows as a table as it opens; off, as its text. The bar over it changes it for that file",
        default = true,
    )
    override val settings: List<LanguageSetting<*>> get() = listOf(OPENS_AS_TABLE)

    /** A file of delimiter-separated values (CSV, TSV, by its name) as a table; null for any other file. */
    private val TABLE = DocumentData { document -> if (DelimitedFormat.isTable(document.file.name)) TableState(document.editor, document.file.name) else null }

    /** [document]'s table, made as it opens ([prepare]) or first shows; null where its file is no table. */
    fun table(document: CodeDocument): TableState? = document.data(TABLE)

    /**
     * The largest table it opens: a table is read in place, its records found by line, at about four times its size in
     * memory (100 MB measured at 407 MB).
     */
    const val MAX_TABLE_BYTES = 256L shl 20

    // Its records are found as the file opens, so the table's first frame need not.
    override fun prepare(document: CodeDocument) {
        table(document)
    }

    override fun largestFile(fileName: String): Long? = if (DelimitedFormat.isTable(fileName)) MAX_TABLE_BYTES else null

    override fun modes(document: CodeDocument): DocumentModes? = table(document)?.let { table ->
        val view = TableDocumentView(document, table)
        DocumentModes(listOf(view), if (OPENS_AS_TABLE.value) DocumentMode.View(view) else DocumentMode.Source, order = listOf(DocumentMode.View(view), DocumentMode.Source))
    }

    @Composable
    override fun RowScope.BarEnd(document: CodeDocument) {
        table(document)?.let { with(TableDocumentView) { Separators(it) } }
    }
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
            TableFindBar(table) { panel.focus.requestFocus() }
            TableView(table, CodeThemes.current, Modifier.weight(1f), focusRequester = panel.focus, takeKeys = panel.takeKeys) { event ->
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
        // Shown while the view's sort or filters differ from the file: they are the view's until applied.
        if (table.sort.isNotEmpty() || table.holdsBack) {
            var open by remember { mutableStateOf(false) }
            androidx.compose.foundation.layout.Box {
                IconButton(Icons.Save, "Apply the sort or filters to the file".loc, selected = open) { open = !open }
                if (open) {
                    toolkit.ui.PopupMenu(applyItems(table, work).drop(1), onDismiss = { open = false; panel.focus.requestFocus() }, below = true)
                }
            }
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
        TableStatus(table)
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
