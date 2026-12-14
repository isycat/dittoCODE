package ditto.ide.modules

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.KotlinDocumentAnalysis
import ditto.ide.LanguageModule
import ditto.ide.code.CodeFormat
import ditto.ide.code.FormatterNames
import ditto.ide.code.Language
import ditto.ide.code.jvmFormatter
import ditto.ide.code.kotlin.kotlinAnalyses
import ditto.ide.code.languages.KotlinLanguage
import kotlinx.coroutines.CoroutineScope

/** Kotlin: analysed by Kotlin's compiler, formatted by ktlint, both in the JVM part. */
object KotlinModule : LanguageModule(KotlinLanguage) {
    override fun formatter(language: Language): CodeFormat.Formatter? = jvmFormatter(language, FormatterNames.KTLINT)

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
        kotlinAnalyses?.let { KotlinDocumentAnalysis(it, document, documents, scope, marks) }
}
