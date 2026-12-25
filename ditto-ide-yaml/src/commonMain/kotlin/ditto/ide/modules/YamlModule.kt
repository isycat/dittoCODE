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
import ditto.ide.YamlAnalysis
import ditto.ide.StructureNode
import ditto.ide.code.CodeFormat
import ditto.ide.code.Language
import ditto.ide.code.languages.DataOutlines
import ditto.ide.code.languages.YamlLanguage
import ditto.ide.yaml.format.YamlFormat
import kotlinx.coroutines.CoroutineScope

/** YAML: checked, its aliases completed and followed, formatted as Prettier formats it, outlined by its keys. */
object YamlModule : LanguageModule(YamlLanguage) {
    override val icon: ImageVector get() = Icons.Data
    override val mark: FileMark get() = FileMark.Data
    override val formatting: SourceText get() = "Formatted as Prettier formats it, as Red Hat's YAML extension for VS Code runs it"
    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = YamlAnalysis(document, documents, marks)
    override fun formatter(language: Language): CodeFormat.Formatter = YamlFormat
    override val outline: (String) -> List<StructureNode> get() = DataOutlines::yaml
}

class YamlModules : ditto.ide.LanguageModules {
    override val modules = listOf(YamlModule)
}
