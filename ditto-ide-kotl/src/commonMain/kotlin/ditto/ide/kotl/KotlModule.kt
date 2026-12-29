package ditto.ide.kotl

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.CodeIntelligence
import ditto.ide.CodeIntelligenceAnalysis
import ditto.ide.CodeRunner
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.LanguageModules
import ditto.ide.code.CodeMark
import ditto.ide.code.Language
import ditto.ide.code.kotlin.KotlIntelligence
import ditto.ide.code.kotlin.KotlRunner
import ditto.ide.code.kotlin.KotlinDialectFiles
import ditto.ide.code.languages.KotlinLanguage
import kotlinx.coroutines.CoroutineScope
import toolkit.text.SourceText

/**
 * Optional in-process kotl interpreter support for [KotlinLanguage] (CODE-25, CODE-43): runs `kotl` code blocks in
 * Markdown notebooks and provides fallback completion, signatures and `.kotl` diagnostics wherever Kotlin's compiler
 * does not run. Programs embedding `ditto-ide-module` without needing kotl omit this module and never link the
 * interpreter.
 */
object KotlModule : LanguageModule() {
    /** Multiplatform in-process intelligence for `.kotl` / Kotlin-subset scripts (runs on Wasm, Native, and JVM). */
    val intelligence: CodeIntelligence by lazy { KotlIntelligence() }

    override val id: String get() = "kotl"
    override val name: SourceText get() = "kotl"
    override fun serves(language: Language): Boolean = language === KotlinLanguage

    // kotl runs in this process; Kotlin itself does not run here.
    override fun runner(language: Language, name: String): CodeRunner? = if (name == "kotl") KotlRunner else null

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
        localIntelligence(document.name)?.let { CodeIntelligenceAnalysis(it, document.editor, marks) }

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

class KotlModules : LanguageModules {
    override val modules = listOf(KotlModule)
}
