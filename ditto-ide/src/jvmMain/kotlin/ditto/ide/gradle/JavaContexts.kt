package ditto.ide.gradle

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path

/**
 * What Java's analysis compiles a file with. In a Gradle build, that of the source set holding it: its class path, the
 * directories of the Java compiled with it (its friends', those of the projects it uses) and what javac cannot read
 * beside it (their Kotlin). Outside every build, the Java alone, as `java File.java` runs a program: the JDK and the
 * directory its package starts in. A file its build names nowhere, or whose build is not read, is not known (`full`
 * false): only its syntax is checked, as nothing else of it could be told rightly.
 */
internal object JavaContexts {
    suspend fun of(file: Path): String = withContext(Dispatchers.IO) {
        val path = file.toAbsolutePath().normalize()
        val build = GradleBuilds.buildOf(path) ?: return@withContext alone(path)
        // The model kept on disk, else Gradle's first read, however long it takes.
        if (build.model == null && build.failure == null) GradleBuilds.revisions.first { build.model != null || build.failure != null }
        val model = build.model ?: return@withContext unknown()
        val at = build.inModel(path)
        val set = model.sourceSetOf(at) ?: besideKotlin(model, at) ?: return@withContext unknown()
        val byId = model.sourceSets.associateBy { it.id }
        val used = (set.friends + set.sees + set.dependsOn).mapNotNull(byId::get)
        val sets = listOf(set) + used
        // What their Kotlin was last built to, where it was: what a name of the Kotlin beside the Java resolves by.
        val built = sets.flatMap { it.makes }.filter { Files.exists(Path.of(it)) }
        val generated = sets.map { Path.of(it.directory, "build", "generated", "sources", "annotationProcessor", "java", it.id.substringAfterLast(':').substringAfterLast('/')) }
            .filter(Files::isDirectory).map(Path::toString)
        val javaRoots = sets.flatMap { it.roots + javaBeside(it) }.distinct() + generated
        context(
            full = true,
            classpath = (set.classpath + set.friendsClasspath + built).distinct(),
            sources = javaRoots,
            search = model.sourceSets.flatMap { it.roots + javaBeside(it) }.distinct(),
            kotlin = sets.flatMap { it.roots }.distinct(),
            release = set.javaRelease,
            args = set.javaArgs,
        )
    }

    /** `src/<set>/java`, which a multiplatform JVM set compiles with its Kotlin and names as none of its directories. */
    private fun javaBeside(set: GradleModel.SourceSet): List<String> {
        val name = set.id.substringAfterLast(':')
        val java = Path.of(set.directory, "src", name, "java")
        return if (set.multiplatform && Files.isDirectory(java)) listOf(java.toString()) else emptyList()
    }

    private fun besideKotlin(model: GradleModel, file: Path): GradleModel.SourceSet? =
        model.sourceSets.firstOrNull { set -> javaBeside(set).any { file.startsWith(it) } }

    /** A file of no build: compiled against the JDK and the directory its package starts in, as a terminal runs it. */
    private fun alone(file: Path): String {
        val declared = runCatching { Regex("(?m)^\\s*package\\s+([\\w.]+)\\s*;").find(Files.readString(file))?.groupValues?.get(1) }.getOrNull()
        var root: Path? = file.parent
        for (name in declared?.split('.').orEmpty().asReversed()) root = root?.takeIf { it.fileName?.toString() == name }?.parent
        val roots = listOfNotNull(root?.toString())
        return context(full = true, sources = roots, search = roots)
    }

    private fun unknown(): String = context(full = false)

    private fun context(
        full: Boolean, classpath: List<String> = emptyList(), sources: List<String> = emptyList(), search: List<String> = emptyList(),
        kotlin: List<String> = emptyList(), release: Int = 0, args: List<String> = emptyList(),
    ): String {
        fun list(items: List<String>) = JsonArray(items.map(::JsonPrimitive))
        return buildJsonObject {
            put("full", full)
            put("classpath", list(classpath))
            put("sources", list(sources))
            put("search", list(search))
            put("kotlin", list(kotlin))
            put("release", release)
            put("args", list(args))
        }.toString()
    }
}
