package ditto.ide.app

import ditto.ide.PageFiles
import toolkit.files.FilePath
import toolkit.files.Preferences

/**
 * What a first visit works in: a small project of the kinds of file the program edits, kept among the origin's files
 * once. It is the person's from then on: changed or deleted, it is never put back.
 */
internal object Sample {
    val DIRECTORY: FilePath = FilePath.of("/hello")

    private const val SHIPPED = "sample/"
    private const val KEPT = "sample.kept"

    /** Keeps the sample among the page's files, where this browser never had it; whether it did so. */
    fun keep(shipped: Map<String, ByteArray>): Boolean {
        val preferences = Preferences.ofProgram("ide")
        if (preferences.read(KEPT) != null) return false
        preferences.write(KEPT, "true")
        if (PageFiles.kindNow(DIRECTORY) != null) return false
        for ((path, bytes) in shipped) if (path.startsWith(SHIPPED)) PageFiles.writeNow(DIRECTORY.resolve(path.removePrefix(SHIPPED)), bytes)
        return true
    }
}
