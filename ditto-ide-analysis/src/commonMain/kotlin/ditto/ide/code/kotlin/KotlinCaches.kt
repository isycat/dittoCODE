package ditto.ide.code.kotlin

/** Names of what the Kotlin analysis keeps on disk, which a program without it reads too. */
object KotlinCaches {
    /** The directory library sources are unpacked to, in the installed program's cache. */
    const val LIBRARY_SOURCES = "library-sources"

    /** Where a project says which of its Kotlin files was analysed last, in the program's directory in it. */
    const val LAST = "cache/kotlin-marks/last"
}
