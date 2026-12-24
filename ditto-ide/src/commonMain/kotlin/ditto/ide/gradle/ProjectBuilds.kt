package ditto.ide.gradle

import com.isycat.editormodule.services.call
import toolkit.files.FilePath

/** What a source root holds: a source set's code, or a test set's. */
enum class CodeRoot { SOURCE, TEST }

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

/** Whether a file called [name] is one Gradle reads a build from: a script, a version catalog, the properties. */
fun isBuildFile(name: String): Boolean =
    name.endsWith(".gradle.kts") || name.endsWith(".gradle") || name == "gradle.properties" || ditto.ide.toml.TomlCatalog.isCatalog(name)

/** Gradle's settings scripts: a directory with one is a build's root, as Gradle 9 finds one (a build script alone is none). */
val GRADLE_SETTINGS = listOf("settings.gradle.kts", "settings.gradle")

/**
 * The builds' models as a service, for the native program, which reads them in the JVM it starts inside itself, as the
 * JVM program reads them ([ProjectBuilds]).
 */
interface BuildModels {
    /** The build [dir] is in opened: read, and the Kotlin parser made ready. */
    suspend fun open(dir: String)

    /** [ProjectBuilds.buildFileShown] of [file]. */
    suspend fun buildFileShown(file: String)

    /** Waits until the builds' models have been read past [revision]; the revision then. */
    suspend fun next(revision: Long): Long

    /** The source roots of every build read, by their paths: true for a test set's. */
    suspend fun codeRoots(): Map<String, Boolean>

    /** [ProjectBuilds.failureOf] of [dir]. */
    suspend fun failureOf(dir: String): String?

    /** [ProjectBuilds.javaContext] of [file]. */
    suspend fun javaContext(file: String): String
}

/** [BuildModels]' calls as messages. */
object BuildModelsCodec : com.isycat.editormodule.services.ServiceCodec<BuildModels> {
    override val id = "ditto.ide.gradle.BuildModels"
    override val version = 3

    /** The JVM's implementation. */
    const val IMPLEMENTATION = "ditto.ide.gradle.JvmBuildModels"

    private const val OPEN = 0
    private const val NEXT = 1
    private const val CODE_ROOTS = 2
    private const val FAILURE = 3
    private const val JAVA_CONTEXT = 4
    private const val BUILD_FILE_SHOWN = 5

    override fun client(calls: com.isycat.editormodule.services.ServiceCalls): BuildModels = object : BuildModels {
        override suspend fun open(dir: String) = calls.call(OPEN, { string(dir) }) { }

        override suspend fun buildFileShown(file: String) = calls.call(BUILD_FILE_SHOWN, { string(file) }) { }

        override suspend fun next(revision: Long) = calls.call(NEXT, { long(revision) }) { long() }

        override suspend fun codeRoots() = calls.call(CODE_ROOTS, { }) { list { string() to boolean() }.toMap() }

        override suspend fun failureOf(dir: String) = calls.call(FAILURE, { string(dir) }) { if (boolean()) string() else null }

        override suspend fun javaContext(file: String) = calls.call(JAVA_CONTEXT, { string(file) }) { string() }
    }

    override suspend fun dispatch(
        service: BuildModels, method: Int, request: com.isycat.editormodule.services.MessageReader, reply: com.isycat.editormodule.services.MessageWriter,
    ) = when (method) {
        OPEN -> service.open(request.string())
        NEXT -> reply.long(service.next(request.long()))
        CODE_ROOTS -> reply.list(service.codeRoots().entries.toList()) { (dir, test) -> string(dir); boolean(test) }
        FAILURE -> {
            val failure = service.failureOf(request.string())
            reply.boolean(failure != null)
            if (failure != null) reply.string(failure)
            Unit
        }
        JAVA_CONTEXT -> reply.string(service.javaContext(request.string()))
        BUILD_FILE_SHOWN -> service.buildFileShown(request.string())
        else -> error("$id has no call $method")
    }
}
