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
import ditto.ide.code.CodeMark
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
            ?: if (isKotl(fileName)) "kotl" else language.displayName

    // kotl runs in this process; Kotlin itself does not run here.
    override fun runner(language: Language, name: String): ditto.ide.CodeRunner? = if (name == "kotl") ditto.ide.code.kotlin.KotlRunner else null

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? {
        KotlinDocumentAnalysis.create(document, documents, scope, marks)?.let { return it }
        val local = localIntelligence(document.name) ?: return null
        val compiler = if (document.name.endsWith(".kt")) documents.standaloneK2 else null
        return CodeIntelligenceAnalysis(compiler?.forDocument(document, documents, local) ?: local, document.editor, marks)
    }

    /**
     * What this process says itself of a file named [name], where Kotlin's compiler runs nowhere: kotl's analyser, whose
     * mistakes are a kotl script's alone. It reads less than Kotlin (no imports, for one), so of a Kotlin file it says
     * only offers and signatures; and nothing (null) of a program's dialect, whose own library it doesn't know.
     */
    internal fun localIntelligence(name: String): CodeIntelligence? = when {
        KotlinDialectFiles.of(name) != null -> null
        isKotl(name) -> KotlIntelligence(name)
        else -> WithoutProblems(KotlIntelligence(name))
    }

    private class WithoutProblems(private val analyser: CodeIntelligence) : CodeIntelligence by analyser {
        override fun diagnose(text: String): List<CodeMark> = emptyList()
    }

    private fun isKotl(name: String) = name.substringAfterLast('.', "").equals("kotl", ignoreCase = true)
}

class KotlinModules : ditto.ide.LanguageModules {
    override val modules = listOf(KotlinModule)
}
