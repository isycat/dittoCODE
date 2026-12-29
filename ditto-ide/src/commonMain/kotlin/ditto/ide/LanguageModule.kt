package ditto.ide

import androidx.compose.runtime.Composable
import ditto.ide.code.CodeFormat
import toolkit.text.SourceText
import ditto.ide.code.Language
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

    /** Names it among the modules, in the keys of its settings: its first language's id. */
    open val id: String get() = languages.first().id

    /** What its Preferences page under Code is called: its first language's name. */
    open val name: SourceText get() = languages.first().displayName

    /** What its files are known by in the file tree and their tabs, and its Preferences page, which shows the icon. */
    open val mark: FileMark get() = FileMark.Code

    /** What its default formatter does, said under Format on save on its page: its formatter's name; null where it has none. */
    open val formatting: SourceText? get() = languages.firstNotNullOfOrNull { formatter(it) }?.let { "Formatted with ${it.name}" }

    /** Its own settings, on its page after Format on save, in this order. */
    open val settings: List<LanguageSetting<*>> get() = emptyList()

    /** Whether its files are formatted as they are saved (its page); null where it has no formatter ([formatting]). */
    val formatOnSave: LanguageSetting.Toggle? by lazy {
        if (formatting == null) {
            null
        } else {
            LanguageSetting.Toggle(
                "ide-$id-format-on-save", "Format on save",
                "Each save lays the file out with its formatter, as Reformat Code (Ctrl+Alt+L) does. The first save of a file laid out otherwise rewrites its layout",
                // Kept for every language at once before each had its own.
                was = listOf("ide-format-on-save", "ide-format-kotlin-on-save"),
            )
        }
    }

    /**
     * Whether a plain middle press autoscrolls in its languages' code editors (true) or selects columns (false), where
     * the module chooses for itself (one of its own [settings], read here); null, as by default, follows the one choice
     * for every code editor (Preferences ▸ Code ▸ Mouse, [ditto.ide.code.MiddleButton]).
     */
    open val middleButtonAutoscroll: Boolean? get() = null

    /** Every setting on its page: [formatOnSave], then its own. */
    val allSettings: List<LanguageSetting<*>> get() = listOfNotNull(formatOnSave) + settings

    /** [language]'s default formatter, for Reformat Code and formatting on save; null where it has none. */
    open fun formatter(language: Language): CodeFormat.Formatter? = null

    /** [document]'s analysis; null where the language has none here. Its problems and hints go to [marks]. */
    open fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? = null

    /** How [document] can show besides its source, and what it shows first; null where it shows only its source. */
    open fun modes(document: CodeDocument): com.isycat.editormodule.ui.DocumentModes? = null

    /** How a block of [language] shows in another document (Markdown's fences); null, as by default, where as code. */
    open fun block(language: Language): CodeBlockView? = null

    /**
     * What runs [language]'s code where a block names it [name] (a fence's first word, as `kotl`), a notebook's blocks
     * as one program; null, as by default, where it cannot run.
     */
    open fun runner(language: Language, name: String): CodeRunner? = null

    /** Its languages' own keys, for the keys page: declared there before any of its documents opens. */
    open val keys: List<toolkit.appshell.keys.KeyDeclaration> get() = emptyList()

    /** [document]'s own keys, heard before the code editor's (Markdown's formatting keys), of those it declares in [keys]. */
    open fun keyActions(document: CodeDocument): List<toolkit.appshell.keys.KeyAction> = emptyList()

    /** Reads ahead what [document] shows first, as it opens off the UI thread (a table's records); [document]'s file is one of its languages'. */
    open fun prepare(document: CodeDocument) {}

    /** The largest file named [fileName] it opens, where that is not the editor's own ([CodeDocuments.MAX_BYTES]); null where it is. */
    open fun largestFile(fileName: String): Long? = null

    /**
     * What floats over [document] in the middle of its foot, whichever way it shows: its own tools, in a [DocumentBar]
     * (Markdown's Run all); nothing by default.
     */
    @Composable
    open fun Floating(document: CodeDocument) {}

    /** What the [StatusPill] shows of [document], before its encoding (a table's separator). */
    @Composable
    open fun StatusEnd(document: CodeDocument) {}

    /** What the [StatusPill] calls [language] in a file named [fileName]: a dialect's own name where the file is one. */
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
         * Gives the editor [modules], as the program is built with them (Markdown, in its own build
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
            // A superset already installed (e.g. a program adding optional modules beside the defaults): keep it.
            if (given != null && given!!.containsAll(modules)) return
            given = modules
        }

        /**
         * Every module the editor has: those [install]ed, or where none were, those this process finds of
         * itself ([foundModules]), then those its plugins bring ([ditto.ide.plugins.Plugins]).
         */
        val all: List<LanguageModule> by lazy {
            read = true
            val base = given ?: foundModules()
            val modules = if (given != null) base + foundModules().filter { it !in base } else base
            modules + ditto.ide.plugins.Plugins.modules(ditto.ide.plugins.Plugins.all, modules.flatMap { it.languages })
        }

        /** Has every module read its settings again from where they are kept now ([IdeSettings.store]), where any is read. */
        fun reloadSettings() {
            if (read) all.forEach { module -> module.allSettings.forEach { it.reload() } }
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

        /** What runs [language]'s code where a block names it [name]: its own module's, else the first another module adds; null where none does. */
        fun runnerFor(language: Language, name: String): CodeRunner? =
            serving(language).firstNotNullOfOrNull { it.runner(language, name) }
    }
}

/** What a module keeps for each document, made by [make] the first time the document is asked for it ([CodeDocument.data]). */
class DocumentData<T>(val make: (CodeDocument) -> T)

/** What a module keeps for a set of open documents (a project's index), made by [make] the first time it is asked for ([CodeDocuments.data]). */
class DocumentsData<T : Any>(val make: (CodeDocuments) -> T)
