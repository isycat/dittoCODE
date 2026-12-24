package ditto.ide

import kotlinx.coroutines.CoroutineScope
import toolkit.files.FilePath

/**
 * What the tools beside the program give the documents: library sources, `.editorconfig`, Kotlin's dialects, project words
 * and symbols. A document's analysis and formatter are its language's ([LanguageModule]).
 */
internal expect object LanguageServices {
    /** Whether [file] is a library's source, unpacked to be read: never edited. */
    fun isLibrarySource(file: FilePath): Boolean

    /** [file], an `.editorconfig`, was saved: the formatters read it again. */
    fun editorConfigSaved(file: FilePath)

    /** The name of the Kotlin dialect on the class path a file named [fileName] is written in; null where it is none. */
    fun dialectName(fileName: String): String?

    /** Teaches the spell checker the words of the project in [root]: its names and its libraries' classes. Blocks. */
    fun learnProjectWords(root: FilePath)

    /** The declarations of the project in [root], for Go to Symbol; null where no language here finds them. */
    fun symbolsOf(root: FilePath): SymbolSource?

    /** A host's [CodeDocuments] were made. */
    fun documentsOpened()

    /** A host's [CodeDocuments] closed: what the tools keep running for them ends with the last. */
    fun documentsClosed()
}

/** Opens [link] (a web page, a mail) in the person's own program for it: whether it opened. */
internal expect fun openOutside(link: String): Boolean

/** Runs [block], which blocks, on the IO threads; on the JVM interrupted where the caller is cancelled. */
expect suspend fun <T> interruptible(block: () -> T): T
