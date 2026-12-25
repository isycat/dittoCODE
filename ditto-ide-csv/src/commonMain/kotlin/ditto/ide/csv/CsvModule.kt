package ditto.ide.csv

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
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
import com.isycat.compose.ditto.DittoIcons
import ditto.ide.FileMark
import ditto.ide.code.CodeThemes
import toolkit.text.loc
import toolkit.ui.Icons

/** Comma- and tab-separated values, seen and edited as a table by default. */
object CsvModule : LanguageModule(DelimitedLanguage.CSV, DelimitedLanguage.TSV) {
    override val name: SourceText get() = "CSV and TSV"
    override val icon: ImageVector get() = Icons.Grid
    override val mark: FileMark get() = FileMark(DittoIcons.TableChart, Color(0xFF5DBB63))

    /** How a file of values shows as it opens: as a table, or as its text. */
    val OPENS_AS_TABLE = LanguageSetting.Toggle(
        "ide-csv-opens-as-table", "Opens as a table", "A CSV or TSV file shows as a table as it opens; off, as its text. The switch over it changes it for that file",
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
    override fun StatusEnd(document: CodeDocument) {
        table(document)?.let { Separators(it) }
    }
}

/** A file of delimiter-separated values as a table of cells, seen and edited as one. */
internal class TableDocumentView(private val document: CodeDocument, private val table: TableState) : CodeDocumentView {
    override val name: String get() = "Table".loc
    override val icon get() = Icons.Grid
    override val tip: String get() = "See and edit it as a table of cells".loc
    override val edits: Boolean get() = true

    override val coversSwitch: Boolean get() = table.findShown || table.filtering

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
        TableView(table, CodeThemes.current, modifier, focusRequester = panel.focus, takeKeys = panel.takeKeys) { event ->
            // Saving is the document's; every other key is the table's, the text's own keys being for its source.
            val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
            if (event.type == KeyEventType.KeyDown && control && !event.isShiftPressed && event.key == Key.S && !document.asksWhere) {
                panel.documents.saveSoon(document)
                true
            } else {
                false
            }
        }
    }

    @Composable
    override fun BoxScope.Floats() {
        val panel = LocalCodePanel.current
        val work = rememberCoroutineScope()
        val backToTable: () -> Unit = { panel.focus.requestFocus() }
        TableTools(table, work, backToTable)
        TableFindPanel(table, backToTable)
        TableFilterPanel(table, work, backToTable)
        ApplyQuestion(table, work, backToTable)
    }

    @Composable
    override fun Status(): Boolean {
        TableStatus(table)
        return true
    }
}
