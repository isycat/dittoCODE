package ditto.ide

import ditto.ide.code.CodeFormat
import ditto.ide.code.Language
import ditto.ide.modules.builtInModules
import kotlinx.coroutines.CoroutineScope

/**
 * One file type's support in the editor (IDE-137): its [languages] (how they read, colour by kinds of text, comment,
 * pair brackets and fold), its default formatter, its analysis and its outline. The editor knows a language only
 * through its module.
 */
abstract class LanguageModule(vararg languages: Language) {
    /** The languages it brings, as the language picker lists them. */
    val languages: List<Language> = languages.toList()

    /** [language]'s default formatter, for Reformat Code and formatting on save; null where it has none. */
    open fun formatter(language: Language): CodeFormat.Formatter? = null

    /** [document]'s analysis; null where the language has none here. Its problems and hints go to [marks]. */
    internal open fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? = null

    /** What the status bar calls [language] in a file named [fileName]: a dialect's own name where the file is one. */
    open fun nameIn(language: Language, fileName: String): String = language.displayName

    /** The declarations of a text, for File Structure where its analysis gives none; null where the language cannot say. */
    open val outline: ((String) -> List<StructureNode>)? get() = null

    companion object {
        /** Every module the editor has, in the order the language picker lists their languages. */
        val all: List<LanguageModule> by lazy { builtInModules() }

        /** The module that brings [language]; null for plain text. */
        fun of(language: Language): LanguageModule? = all.firstOrNull { language in it.languages }
    }
}
