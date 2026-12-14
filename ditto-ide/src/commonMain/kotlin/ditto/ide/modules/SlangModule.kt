package ditto.ide.modules

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.SlangDocumentAnalysis
import ditto.ide.code.CodeFormat
import ditto.ide.code.FormatterNames
import ditto.ide.code.Language
import ditto.ide.code.jvmFormatter
import ditto.ide.code.languages.SlangLanguage
import kotlinx.coroutines.CoroutineScope

/** Slang: problems from slangd, formatted by clang-format. */
object SlangModule : LanguageModule(SlangLanguage) {
    override fun formatter(language: Language): CodeFormat.Formatter? = jvmFormatter(language, FormatterNames.CLANG_FORMAT)

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        SlangDocumentAnalysis(document, documents, marks)
}
