package ditto.ide.slang

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.DocumentsData
import ditto.ide.code.CodeFormat
import ditto.ide.code.Language
import kotlinx.coroutines.CoroutineScope

/** Slang: problems from slangd, formatted by clang-format. */
object SlangModule : LanguageModule(SlangLanguage) {
    override fun formatter(language: Language): CodeFormat.Formatter? = slangFormatter(language)

    /**
     * The shaders' names, as Slang's own completion and going to definitions find them ([SlangIndex]): a module imported
     * from beside its shader or from the directory open, read from its open document where it is one.
     */
    private val INDEX = DocumentsData { documents -> SlangIndex(documents.host.root, emptyList(), documents::openText) }

    /** The index of the shaders [documents] are in. */
    fun index(documents: CodeDocuments): SlangIndex = documents.data(INDEX)

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        SlangDocumentAnalysis(document, documents, marks)
}
