package ditto.ide.app

import toolkit.shell.FileOpener
import toolkit.shell.FileType

/**
 * The files the IDE opens, which it is listed under Open with for, as [IdeProduct.name], on the person's computer, never taking one from the
 * program a double-click starts (Windows' OpenWithProgids, a Linux desktop entry naming their types, macOS's Open With
 * menu): the code and text it edits, as its resource `opens.tsv` lists them, which macOS's packaging reads as well.
 */
class IdeFiles(product: IdeProduct) : FileOpener {
    override val id = "ide"
    override val name = product.name
    override val fileTypes: List<FileType> get() = TYPES
    override val takesDefault = false
    override val categories = listOf("Development", "IDE", "TextEditor")

    companion object {
        /** The types `opens.tsv` lists. */
        val TYPES: List<FileType> by lazy { read(checkNotNull(IdeFiles::class.java.getResource("opens.tsv")) { "the IDE carries no opens.tsv" }.readText()) }

        /** The types [table] lists, a line each, its fields between tabs, `#` starting a comment. */
        fun read(table: String): List<FileType> = table.lines().map { it.substringBefore('#').trimEnd() }.filter { it.isNotBlank() }.map { line ->
            val fields = line.split('\t')
            require(fields.size == 5 && fields[4] in setOf("yes", "no")) { "opens.tsv: $line is no extension, description, MIME type, identifier and yes or no" }
            FileType(fields[0], fields[1], fields[2], fields[3], declares = fields[4] == "yes")
        }
    }
}

/** Whether the IDE may offer to be listed under Open with ([toolkit.appshell.FileTypesOffer]), kept in its preferences. */
object IdeFileTypesChoice : toolkit.appshell.FileTypesChoice {
    private const val KEY = "ide-app-offer-file-types"

    override var offerFileTypes: Boolean
        get() = toolkit.files.Preferences.shared().read(KEY)?.trim() != "false"
        set(value) = toolkit.files.Preferences.shared().write(KEY, value.toString())
}
