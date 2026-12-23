package ditto.ide.module

import ditto.ide.CodeDocument
import ditto.ide.code.CodeEditor
import toolkit.files.FilePath

/**
 * What a host tells the IDE's code documents in one of its contexts ([IdeCode]) beyond the directory it works in, as an
 * engine's editor does of its project: where paths show from and the code's sources are, files kept from view or only
 * read, documents of its own that hold their files' code, what Find in Files also searches and opens its own way, and
 * the tab each document shows in. Given as a service of the context ([com.isycat.editormodule.extension.DocumentContext.service]);
 * a host that gives none has every default.
 */
interface IdeCodeHost {
    /** The directory paths show from and Find in Files searches; null: the directory the host works in. */
    val root: FilePath? get() = null

    /** Where the code's own sources are, analysed as one module where no build says; null: as the directory says ([IdeDirectory.sourceDirectoryOf]). */
    val sourceDirectory: FilePath? get() = null

    /** Why [file] is kept from view, where it is; null where it shows. */
    fun keptFromView(file: FilePath): String? = null

    /** Whether [file] opens to be read and not edited, besides a library's sources, which always are. */
    fun readOnly(file: FilePath): Boolean = false

    /** Called as [file] is about to open as code: a host whose own documents hold their files' code opens that document. */
    fun opening(file: FilePath) {}

    /**
     * [document]'s file went, deleted, renamed or moved by another program, or one is there again, as its
     * [CodeDocument.missing] says. Its tab says so itself, and its Save asks where to write it ([IdeTab.untitled]).
     */
    fun missing(document: CodeDocument) {}

    /** Texts the host has open elsewhere, each with its file, which Find in Files searches with the code documents'. */
    fun otherTexts(): Map<FilePath, String> = emptyMap()

    /** Opens a match of Find in Files in [file] the host's own way (a shader in its shader editor): its editor; null to open it as code. */
    fun openMatch(file: FilePath, line: Int, column: Int): CodeEditor? = null

    /** The tab [document] shows in, made once for it. */
    fun tab(code: IdeCode, document: CodeDocument): IdeTab = IdeTab(code, document)
}
