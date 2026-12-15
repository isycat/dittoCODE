package ditto.ide.modules

import ditto.ide.LanguageSetting
import toolkit.text.SourceText
import androidx.compose.ui.graphics.vector.ImageVector
import toolkit.ui.Icons
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentData
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import ditto.ide.table.DelimitedFormat
import ditto.ide.table.TableState
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.JsonAnalysis
import ditto.ide.LanguageModule
import ditto.ide.TableDocumentView
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import ditto.ide.TomlAnalysis
import ditto.ide.YamlAnalysis
import ditto.ide.StructureNode
import ditto.ide.code.CodeFormat
import ditto.ide.code.FormatterNames
import ditto.ide.code.Language
import ditto.ide.code.jvmFormatter
import ditto.ide.code.languages.DataOutlines
import ditto.ide.code.languages.DelimitedLanguage
import ditto.ide.code.languages.JsonFormat
import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.languages.YamlLanguage
import ditto.ide.yaml.format.YamlFormat
import kotlinx.coroutines.CoroutineScope

/** JSON: checked and formatted as VS Code checks and formats it, outlined by its keys. */
object JsonModule : LanguageModule(JsonLanguage) {
    override val icon: ImageVector get() = Icons.Data
    override val formatting: SourceText get() = "Formatted as VS Code formats it, with the file's own indent"
    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = JsonAnalysis(document, marks)
    override fun formatter(language: Language): CodeFormat.Formatter = JsonFormat
    override val outline: (String) -> List<StructureNode> get() = DataOutlines::json
}

/** YAML: checked, its aliases completed and followed, formatted as Prettier formats it, outlined by its keys. */
object YamlModule : LanguageModule(YamlLanguage) {
    override val icon: ImageVector get() = Icons.Data
    override val formatting: SourceText get() = "Formatted as Prettier formats it, as Red Hat's YAML extension for VS Code runs it"
    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = YamlAnalysis(document, documents, marks)
    override fun formatter(language: Language): CodeFormat.Formatter = YamlFormat
    override val outline: (String) -> List<StructureNode> get() = DataOutlines::yaml
}

/** TOML: checked against its schema, completed, a version catalog's references followed; formatted by Taplo, outlined by its tables and keys. */
object TomlModule : LanguageModule(TomlLanguage) {
    override val icon: ImageVector get() = Icons.Data
    override val formatting: SourceText get() = "Formatted with Taplo"
    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = TomlAnalysis(document, documents, marks)
    override fun formatter(language: Language): CodeFormat.Formatter? = jvmFormatter(language, FormatterNames.TAPLO)
    override val outline: (String) -> List<StructureNode> get() = DataOutlines::toml
}

/** Comma- and tab-separated values, seen and edited as a table by default. */
object DelimitedModule : LanguageModule(DelimitedLanguage.CSV, DelimitedLanguage.TSV) {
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
