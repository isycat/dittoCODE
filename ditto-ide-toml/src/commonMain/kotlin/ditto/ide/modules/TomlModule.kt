package ditto.ide.modules

import toolkit.text.SourceText
import androidx.compose.ui.graphics.vector.ImageVector
import toolkit.ui.Icons
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.FileMark
import ditto.ide.LanguageModule
import ditto.ide.TomlAnalysis
import ditto.ide.StructureNode
import ditto.ide.code.CodeFormat
import ditto.ide.code.Language
import ditto.ide.code.languages.DataOutlines
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.toml.TomlFormat
import kotlinx.coroutines.CoroutineScope

/** TOML: checked against its schema, completed, a version catalog's references followed; formatted by Taplo, outlined by its tables and keys. */
object TomlModule : LanguageModule(TomlLanguage) {
    override val icon: ImageVector get() = Icons.Data
    override val mark: FileMark get() = FileMark.Data
    override val formatting: SourceText get() = "Formatted with Taplo"
    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = TomlAnalysis(document, documents, marks)
    override fun formatter(language: Language): CodeFormat.Formatter? = TomlFormat.takeIf { it.available }
    override val outline: (String) -> List<StructureNode> get() = DataOutlines::toml
}

class TomlModules : ditto.ide.LanguageModules {
    override val modules = listOf(TomlModule)
}
