package ditto.ide.gradle

import toolkit.files.FilePath

/** What a source root holds: a source set's code, or a test set's. */
enum class CodeRoot { SOURCE, TEST }

/**
 * What a project's build says of its directories, for the file tree: on the JVM Gradle's model ([GradleBuilds]);
 * natively none yet, until the build is read in the worker (IDE-NATIVE-START-d).
 */
expect object ProjectBuilds {
    /** Whether [dir] is in a Gradle build, found without reading it. */
    fun inBuild(dir: FilePath): Boolean

    /** What [dir] is as a source root, as its build names one; null where it names none (or is not read yet). */
    fun codeRootOf(dir: FilePath): CodeRoot?

    /** Makes the Kotlin parser ready ahead of the first file a build's person opens. */
    fun prepareKotlin()

    /** Counts the builds' models read, as state: what shows them reads it to show them again. */
    val revision: Long

    /** What went wrong reading the build [dir] is in, in a line, where something did; null where nothing did. */
    fun failureOf(dir: FilePath): String?
}
