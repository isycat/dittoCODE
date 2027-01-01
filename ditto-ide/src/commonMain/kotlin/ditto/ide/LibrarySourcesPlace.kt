package ditto.ide

import ditto.ide.code.kotlin.KotlinCaches
import toolkit.files.FilePath

/**
 * Where the Kotlin analysis unpacks a library's sources, which open read-only: `cache/library-sources` in the apps
 * directory beside the installed program, as the JVM's toolkit.files.Install.cache names it. Read natively from the JVM
 * part's options, which name the apps directory as the JVM program's launcher does.
 */
internal object LibrarySourcesPlace {
    /** The directory, where the program was installed; null for a run from no install. */
    fun root(): FilePath? = Disk.property("${EditorSettings.productId}.apps")?.takeIf { it.isNotBlank() }?.let { FilePath.of(it).resolve("cache").resolve(KotlinCaches.LIBRARY_SOURCES) }

    /** Whether [file] is a library's source the analysis unpacked. */
    fun holds(file: FilePath): Boolean = root()?.let { file.startsWith(it) } ?: false
}
