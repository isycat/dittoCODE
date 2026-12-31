package ditto.ide.app

import toolkit.files.Product
import toolkit.shell.FileOpener

/** Windows' registry and files, as far as [leaveAppData] needs them. */
interface OldIconSystem {
    fun isFile(path: String): Boolean

    /** The default value of `HKCU\Software\Classes\<key>`, or null. */
    fun read(key: String): String?

    /** Sets the default value of `HKCU\Software\Classes\<key>`. */
    fun write(key: String, value: String)

    /** Removes a file, or a directory with nothing in it. */
    fun delete(path: String)

    /** Tells Explorer that its file types changed. */
    fun changed()
}

/** The classes [apps]' file types are registered as. */
fun documentClasses(apps: List<FileOpener>): List<String> =
    apps.flatMap { app -> app.fileTypes.map { "${Product.id}.${app.id}.${it.extension}" } }.distinct()

/**
 * Takes the document icon an earlier dittoCODE kept in AppData out of it. Those of [classes] that still wear it wear what
 * the program that opens them is registered with (the document icon beside it, else its own); then the file goes, and
 * its directories where nothing else is in them.
 */
fun leaveAppData(localAppData: String, classes: List<String>, system: OldIconSystem) {
    val shared = "$localAppData\\ditto"
    val icons = "$shared\\icons"
    val old = "$icons\\dittocode-doc.ico"
    if (!system.isFile(old)) return
    var written = false
    for (name in classes) {
        val worn = system.read("$name\\DefaultIcon") ?: continue
        if (!worn.replace('/', '\\').contains(old.replace('/', '\\'), ignoreCase = true)) continue
        val command = system.read("$name\\shell\\open\\command")?.trim() ?: continue
        val program = if (command.startsWith('"')) command.drop(1).substringBefore('"') else command.substringBefore(' ')
        val beside = program.substringBeforeLast('\\') + "\\dittocode-doc.ico"
        system.write("$name\\DefaultIcon", "\"${if (system.isFile(beside)) beside else program}\",0")
        written = true
    }
    if (written) system.changed()
    system.delete(old)
    system.delete(icons)
    system.delete(shared)
}
