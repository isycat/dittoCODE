package ditto.ide.modules

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.MarkdownAnalysis
import ditto.ide.StructureNode
import ditto.ide.code.CodeFormat
import ditto.ide.code.Language
import ditto.ide.code.languages.MarkdownLanguage
import ditto.ide.markdown.MarkdownFormat
import ditto.ide.markdown.MarkdownOutline
import kotlinx.coroutines.CoroutineScope

/** Markdown: its links followed, formatted as Markdown All in One formats it, outlined by its headings. */
object MarkdownModule : LanguageModule(MarkdownLanguage) {
    override fun formatter(language: Language): CodeFormat.Formatter = MarkdownFormat

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = MarkdownAnalysis(document, documents)
    override val outline: (String) -> List<StructureNode> get() = MarkdownOutline::of
}
