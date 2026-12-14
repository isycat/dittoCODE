package ditto.ide.modules

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.JsonAnalysis
import ditto.ide.LanguageModule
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
    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = JsonAnalysis(document, marks)
    override fun formatter(language: Language): CodeFormat.Formatter = JsonFormat
    override val outline: (String) -> List<StructureNode> get() = DataOutlines::json
}

/** YAML: checked, its aliases completed and followed, formatted as Prettier formats it, outlined by its keys. */
object YamlModule : LanguageModule(YamlLanguage) {
    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = YamlAnalysis(document, documents, marks)
    override fun formatter(language: Language): CodeFormat.Formatter = YamlFormat
    override val outline: (String) -> List<StructureNode> get() = DataOutlines::yaml
}

/** TOML: checked against its schema, completed, a version catalog's references followed; formatted by Taplo, outlined by its tables and keys. */
object TomlModule : LanguageModule(TomlLanguage) {
    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = TomlAnalysis(document, documents, marks)
    override fun formatter(language: Language): CodeFormat.Formatter? = jvmFormatter(language, FormatterNames.TAPLO)
    override val outline: (String) -> List<StructureNode> get() = DataOutlines::toml
}

/** Comma- and tab-separated values. */
object DelimitedModule : LanguageModule(DelimitedLanguage.CSV, DelimitedLanguage.TSV)
