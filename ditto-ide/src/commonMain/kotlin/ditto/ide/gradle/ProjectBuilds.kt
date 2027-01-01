package ditto.ide.gradle

import toolkit.files.FilePath

/**
 * What a project's build says of its directories, for the file tree: Gradle's model ([GradleBuilds]), read on the JVM,
 * natively in the JVM the program starts inside itself ([BuildModels]).
 */
expect object ProjectBuilds {
    /** Whether [dir] is in a Gradle build, found without reading it. */
    fun inBuild(dir: FilePath): Boolean

    /** What [dir] is as a source root, as its build names one; null where it names none (or is not read yet). */
    fun codeRootOf(dir: FilePath): CodeRoot?

    /** The build [dir] is in opened: the Kotlin parser made ready ahead of the first file of it the person opens. */
    fun opened(dir: FilePath)

    /**
     * A person has [file], one a build is read from ([isBuildFile]), open in front: what reads its build is started
     * where it isn't running, so a change to the file is read as soon as one that follows another.
     */
    fun buildFileShown(file: FilePath)

    /** Counts the builds' models read, as state: what shows them reads it to show them again. */
    val revision: Long

    /**
     * What Java's analysis compiles [file] with, once its build is read, as JSON (`ditto/context`'s fields,
     * [ditto.ide.java]'s server); null where this program reads no builds.
     */
    suspend fun javaContext(file: FilePath): String?

    /** What went wrong reading the build [dir] is in, in a line, where something did; null where nothing did. */
    fun failureOf(dir: FilePath): String?
}
