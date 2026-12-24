package ditto.ide.modules

import toolkit.text.SourceText
import androidx.compose.ui.graphics.vector.ImageVector
import toolkit.ui.Icons
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.FileMark
import ditto.ide.JsonAnalysis
import ditto.ide.LanguageModule
import ditto.ide.StructureNode
import ditto.ide.code.CodeFormat
import ditto.ide.code.Language
import ditto.ide.code.languages.DataOutlines
import ditto.ide.code.languages.JsonFormat
import ditto.ide.code.languages.JsonLanguage
import kotlinx.coroutines.CoroutineScope

/** JSON: checked and formatted as VS Code checks and formats it, outlined by its keys. */
object JsonModule : LanguageModule(JsonLanguage) {
    override val icon: ImageVector get() = Icons.Data
    override val mark: FileMark get() = FileMark.Data
    override val formatting: SourceText get() = "Formatted as VS Code formats it, with the file's own indent"
    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = JsonAnalysis(document, marks)
    override fun formatter(language: Language): CodeFormat.Formatter = JsonFormat
    override val outline: (String) -> List<StructureNode> get() = DataOutlines::json
}

class JsonModules : ditto.ide.LanguageModules {
    override val modules = listOf(JsonModule)
}
