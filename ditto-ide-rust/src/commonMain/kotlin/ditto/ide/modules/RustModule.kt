package ditto.ide.modules

import toolkit.text.SourceText
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.ServerDocumentAnalysis
import ditto.ide.code.rust.RustAnalyzer
import ditto.ide.code.CodeFormat
import ditto.ide.code.FormatterNames
import ditto.ide.code.Language
import ditto.ide.code.jvmFormatter
import ditto.ide.code.languages.RustLanguage
import kotlinx.coroutines.CoroutineScope

/** Rust: analysed by rust-analyzer, formatted by rustfmt. */
object RustModule : LanguageModule(RustLanguage) {
    override val formatting: SourceText get() = "Formatted with rustfmt, as rust-analyzer runs it. It comes with Rust: rustup component add rustfmt"
    override fun formatter(language: Language): CodeFormat.Formatter? = jvmFormatter(language, FormatterNames.RUSTFMT)

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        ServerDocumentAnalysis(document, documents, scope, marks, RustAnalyzer.ACCESS)
}

class RustModules : ditto.ide.LanguageModules {
    override val modules = listOf(RustModule)
}
