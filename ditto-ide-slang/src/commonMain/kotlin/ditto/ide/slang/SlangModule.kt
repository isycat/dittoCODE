package ditto.ide.slang

import androidx.compose.ui.graphics.Color
import toolkit.text.SourceText
import androidx.compose.ui.graphics.vector.ImageVector
import toolkit.ui.Icons
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.DocumentsData
import ditto.ide.FileMark
import ditto.ide.code.CodeFormat
import ditto.ide.code.Language
import ditto.ide.code.startsPrograms
import kotlinx.coroutines.CoroutineScope

/** Slang: problems from slangd, formatted by clang-format. */
object SlangModule : LanguageModule(SlangLanguage) {
    override val icon: ImageVector get() = Icons.Shader
    override val mark: FileMark get() = FileMark(icon, Color(0xFFE88AC0))
    override val formatting: SourceText get() = "Formatted with clang-format, as the Slang extension for VS Code runs it: the file's .clang-format, else the extension's style"
    override fun formatter(language: Language): CodeFormat.Formatter? = SlangFormat.takeIf { startsPrograms }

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
