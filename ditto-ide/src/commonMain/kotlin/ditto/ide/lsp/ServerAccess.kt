package ditto.ide.lsp

import ditto.ide.CodeDocuments
import ditto.ide.code.Place
import toolkit.files.FilePath

/**
 * How a language's documents reach their language server ([LanguageServerClient]), for the editor's features on it
 * ([ditto.ide.ServerDocumentAnalysis]): which server a file has, and what a language adds of its own over the protocol.
 */
interface ServerAccess {
    /** What its analysis is called, to say ("Rust analysis"). */
    val analysisName: String

    /** The running server that reads [file]; null where none runs. */
    fun running(file: FilePath): LanguageServerClient?

    /** The server for [file], started where none runs, for [documents] open; null where none can read it. */
    suspend fun start(file: FilePath, documents: CodeDocuments): LanguageServerClient?

    /** How long after a server stopped it is started again. */
    val retryMillis: Long get() = LanguageServers.RETRY_MILLIS

    /** Has [server] answer for [file], a library source it led to, with no server of its own; nothing by default. */
    fun lend(file: FilePath, server: LanguageServerClient) {}

    /** [lines] of semantic tokens as marks of a theme's kinds of text (a JetBrains scheme's keys); null where the language has none. */
    fun keyMarks(lines: List<IntArray?>): List<IntArray?>? = null

    /** The counts of uses above [file]'s declarations; null where the server gives none. */
    suspend fun lenses(server: LanguageServerClient, file: FilePath): List<Lens>? = null

    /** The name and code of the macro call round [place] expanded; null where it is in none or the server expands none. */
    suspend fun expandMacro(server: LanguageServerClient, file: FilePath, place: Place): Pair<String, String>? = null

    /** What else follows [server] while a document is open on it (a build's cause told); runs until cancelled. */
    suspend fun follow(server: LanguageServerClient, documents: CodeDocuments) {}
}

/** The count of uses above a declaration: [count] uses of the one that begins at [place], whose name is at [target]. */
class Lens(val place: Place, val target: Place, val count: Int)
