package ditto.ide

import kotlinx.coroutines.CoroutineScope
import toolkit.files.FilePath

/**
 * What the tools beside the program give the documents: library sources, Kotlin's dialects and project words. A document's analysis and formatter are its language's ([LanguageModule]).
 */
internal expect object LanguageServices {
    /** Whether [file] is a library's source, unpacked to be read: never edited. */
    fun isLibrarySource(file: FilePath): Boolean

    /** The name of the Kotlin dialect on the class path a file named [fileName] is written in; null where it is none. */
    fun dialectName(fileName: String): String?

    /** The extensions of the files of the Kotlin dialects on the class path ([ditto.ide.code.kotlin.KotlinDialect]). */
    val kotlinDialectExtensions: List<String>

    /** The libraries a project's code is written with where its build names none, whose classes' names are words its prose may hold. */
    fun libraries(): List<FilePath>

    /** A host's [CodeDocuments] were made. */
    fun documentsOpened()

    /** A host's [CodeDocuments] closed: what the tools keep running for them ends with the last. */
    fun documentsClosed()
}

/** Opens [link] (a web page, a mail) in the person's own program for it: whether it opened. */
internal expect fun openOutside(link: String): Boolean

/** Runs [block], which blocks, on the IO threads; on the JVM interrupted where the caller is cancelled. */
expect suspend fun <T> interruptible(block: () -> T): T
