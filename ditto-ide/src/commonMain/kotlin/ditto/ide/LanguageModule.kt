package ditto.ide

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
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

    /** Whether it serves [language]: one of its own, or one of another module's it adds to (a plugin's server for it). */
    open fun serves(language: Language): Boolean = language in languages

    /** [language]'s default formatter, for Reformat Code and formatting on save; null where it has none. */
    open fun formatter(language: Language): CodeFormat.Formatter? = null

    /** [document]'s analysis; null where the language has none here. Its problems and hints go to [marks]. */
    open fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? = null

    /** How [document] can show besides its source, and what it shows first; null where it shows only its source. */
    open fun modes(document: CodeDocument): com.isycat.editormodule.ui.DocumentModes? = null

    /** Its languages' own keys, for the keys page: declared there before any of its documents opens. */
    open val keys: List<toolkit.appshell.keys.KeyDeclaration> get() = emptyList()

    /** [document]'s own keys, heard before the code editor's (Markdown's formatting keys), of those it declares in [keys]. */
    open fun keyActions(document: CodeDocument): List<toolkit.appshell.keys.KeyAction> = emptyList()

    /** Reads ahead what [document] shows first, as it opens off the UI thread (a table's records); [document]'s file is one of its languages'. */
    open fun prepare(document: CodeDocument) {}

    /** The largest file named [fileName] it opens, where that is not the editor's own ([CodeDocuments.MAX_BYTES]); null where it is. */
    open fun largestFile(fileName: String): Long? = null

    /** What the bar over [document] shows at its right end, after its views' tools (a table's separator). */
    @Composable
    open fun RowScope.BarEnd(document: CodeDocument) {}

    /** What the status bar calls [language] in a file named [fileName]: a dialect's own name where the file is one. */
    open fun nameIn(language: Language, fileName: String): String = language.displayName

    /** The declarations of a text, for File Structure where its analysis gives none; null where the language cannot say. */
    open val outline: ((String) -> List<StructureNode>)? get() = null

    /**
     * The TextMate grammars it brings, as directories of VS Code extensions under `ditto/ide/grammars/` in its own
     * resources (each with its `package.json`), read as the editor's own are where the person's VS Code has none.
     */
    open val grammars: List<String> get() = emptyList()

    companion object {
        private var given: List<LanguageModule>? = null
        private var read = false

        /**
         * Gives the editor [modules] besides its own, as the program is built with them (Markdown, in its own build
         * module): before any language is read, as the program starts. Given again, or after the editor found them of itself,
         * the same modules change nothing.
         */
        fun install(modules: List<LanguageModule>) {
            if (given == modules) return
            // Read already: only the modules it has, as a JVM finds them of itself ([foundModules]).
            if (read) {
                check(all.containsAll(modules)) { "language modules are installed before any language is read" }
                return
            }
            given = modules
        }

        /**
         * Every module the editor has: its own, then those [install]ed, or where none were, those this process finds of
         * itself ([foundModules]), then those its plugins bring ([ditto.ide.plugins.Plugins]).
         */
        val all: List<LanguageModule> by lazy {
            read = true
            val modules = builtInModules() + (given ?: foundModules())
            modules + ditto.ide.plugins.Plugins.modules(ditto.ide.plugins.Plugins.all, modules.flatMap { it.languages })
        }

        /** The module that brings [language]; null for plain text. */
        fun of(language: Language): LanguageModule? = all.firstOrNull { language in it.languages }

        /** The modules that serve [language]: the one that brings it, then those that add to it ([serves]). */
        fun serving(language: Language): List<LanguageModule> {
            val own = of(language)
            return listOfNotNull(own) + all.filter { it !== own && it.serves(language) }
        }

        /** [language]'s formatter: its own module's, else the first another module adds; null where none has one. */
        fun formatterFor(language: Language): CodeFormat.Formatter? = serving(language).firstNotNullOfOrNull { it.formatter(language) }

        /** [document]'s analysis: its language's own module's, else the first another module adds; null where none has one. */
        fun analysisOf(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
            serving(document.editor.language).firstNotNullOfOrNull { it.analysis(document, documents, scope, marks) }
    }
}

/** What a module keeps for each document, made by [make] the first time the document is asked for it ([CodeDocument.data]). */
class DocumentData<T>(val make: (CodeDocument) -> T)

/** What a module keeps for a set of open documents (a project's index), made by [make] the first time it is asked for ([CodeDocuments.data]). */
class DocumentsData<T : Any>(val make: (CodeDocuments) -> T)
