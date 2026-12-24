package ditto.ide.modules

import toolkit.text.SourceText
import ditto.ide.CodeIntelligence
import ditto.ide.CodeIntelligenceAnalysis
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
import ditto.ide.code.kotlin.KotlIntelligence
import ditto.ide.code.kotlin.KotlinDialectFiles
import ditto.ide.code.languages.KotlinLanguage
import kotlinx.coroutines.CoroutineScope

/** Kotlin: analysed by Kotlin's compiler, formatted by ktlint, both in the JVM part; kotl analysed in-process everywhere. */
object KotlinModule : LanguageModule(KotlinLanguage) {
    /** Multiplatform in-process intelligence for `.kotl` / Kotlin-subset scripts (runs on Wasm, Native, and JVM). */
    val kotlIntelligence: CodeIntelligence by lazy { KotlIntelligence() }

    override val formatting: SourceText get() = "Formatted with ktlint, the Kotlin standard formatter: its own style unless an .editorconfig above the file says otherwise"
    override val settings: List<LanguageSetting<*>> get() = listOf(ditto.ide.IntroduceVariableChoices.WITH_VAR, ditto.ide.IntroduceVariableChoices.WITH_TYPE)
    override fun formatter(language: Language): CodeFormat.Formatter? = jvmFormatter(language, FormatterNames.KTLINT)

    // A dialect's file (an embedding program's Kotlin) is named by its own language, and read as Kotlin.
    override fun nameIn(language: Language, fileName: String): String =
        KotlinDocumentAnalysis.dialectName(fileName)
            ?: if (fileName.substringAfterLast('.', "").equals("kotl", ignoreCase = true)) "kotl" else language.displayName

    // kotl runs in this process; Kotlin itself does not run here.
    override fun runner(language: Language, name: String): ditto.ide.CodeRunner? = if (name == "kotl") ditto.ide.code.kotlin.KotlRunner else null

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? {
        KotlinDocumentAnalysis.create(document, documents, scope, marks)?.let { return it }
        val local = localIntelligence(document.name) ?: return null
        val compiler = if (document.name.endsWith(".kt")) documents.standaloneK2 else null
        return CodeIntelligenceAnalysis(compiler?.forDocument(document, documents, local) ?: local, document.editor, marks)
    }

    /**
     * What this process says itself of a file named [name], where Kotlin's compiler runs nowhere: kotl's analyser; null for
     * a program's dialect, whose own library that doesn't know, so it would mark sound code as wrong.
     */
    internal fun localIntelligence(name: String): KotlIntelligence? = if (KotlinDialectFiles.of(name) != null) null else KotlIntelligence(name)
}

class KotlinModules : ditto.ide.LanguageModules {
    override val modules = listOf(KotlinModule)
}
