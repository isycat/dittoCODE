package ditto.ide.modules

import toolkit.text.SourceText
import ditto.ide.LanguageSetting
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
import ditto.ide.code.languages.KotlinLanguage
import kotlinx.coroutines.CoroutineScope

/** Kotlin: analysed by Kotlin's compiler, formatted by ktlint. Optional in-process kotl support lives in `ditto-ide-kotl`. */
object KotlinModule : LanguageModule(KotlinLanguage) {
    override val formatting: SourceText get() = "Formatted with ktlint, the Kotlin standard formatter: its own style unless an .editorconfig above the file says otherwise"
    override val settings: List<LanguageSetting<*>> get() = listOf(ditto.ide.IntroduceVariableChoices.WITH_VAR, ditto.ide.IntroduceVariableChoices.WITH_TYPE)
    override fun formatter(language: Language): CodeFormat.Formatter? = jvmFormatter(language, FormatterNames.KTLINT)

    // A dialect's file (an embedding program's Kotlin) is named by its own language, and read as Kotlin.
    override fun nameIn(language: Language, fileName: String): String =
        KotlinDocumentAnalysis.dialectName(fileName)
            ?: if (isKotl(fileName)) "kotl" else language.displayName

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
        KotlinDocumentAnalysis.create(document, documents, scope, marks)

    private fun isKotl(name: String) = name.substringAfterLast('.', "").equals("kotl", ignoreCase = true)
}

class KotlinModules : ditto.ide.LanguageModules {
    override val modules = listOf(KotlinModule)
}
