package ditto.ide

import kotlinx.coroutines.CoroutineScope
import toolkit.files.FilePath

/**
 * What the language tools beside the program give the documents: on the JVM Kotlin's compiler, its formatter and the
 * libraries' sources, rust-analyzer and slangd; natively none yet, until they are served from the worker
 * (IDE-NATIVE-START-d).
 */
internal expect object LanguageServices {
    /** [document]'s analysis, by its language; null for a language with none here. Its problems and hints go to [marks]. */
    fun analysisOf(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis?

    /** Whether [file] is a library's source, unpacked to be read: never edited. */
    fun isLibrarySource(file: FilePath): Boolean

    /** [file], an `.editorconfig`, was saved: the formatters read it again. */
    fun editorConfigSaved(file: FilePath)

    /** The name of the Kotlin dialect a file named [fileName] is written in; null where it is none. */
    fun dialectName(fileName: String): String?

    /** Teaches the spell checker the words of the project in [root]: its names and its libraries' classes. Blocks. */
    fun learnProjectWords(root: FilePath)

    /** The declarations of the project in [root], for Go to Symbol; null where no language here finds them. */
    fun symbolsOf(root: FilePath): SymbolSource?

    /** The code editors' settings were read again from where they are kept now: the services read theirs again. */
    fun settingsReloaded()
}

/** Opens [link] (a web page, a mail) in the person's own program for it: whether it opened. */
internal expect fun openOutside(link: String): Boolean

/** Runs [block], which blocks, on the IO threads; on the JVM interrupted where the caller is cancelled. */
internal expect suspend fun <T> interruptible(block: () -> T): T
