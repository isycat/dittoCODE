package ditto.ide.gradle

import toolkit.files.FilePath
import toolkit.files.path
import kotlinx.coroutines.flow.first

actual object ProjectBuilds {
    actual fun inBuild(dir: FilePath): Boolean = GradleBuilds.inBuild(dir.path)

    actual fun codeRootOf(dir: FilePath): CodeRoot? = GradleBuilds.codeRootOf(dir.path)

    // Its model is read as the file tree first asks for its source roots.
    actual fun opened(dir: FilePath) = ditto.ide.code.kotlin.KotlinParsing.prepare()

    actual fun buildFileShown(file: FilePath) = GradleBuilds.shown(file.path)

    actual val revision: Long get() = GradleBuilds.revision

    actual suspend fun javaContext(file: FilePath): String? = JavaContexts.of(file.path)

    // Else what the build could not resolve, read with the rest of it, or a compiler plugin of it that does not run here: its code is analysed without it.
    actual fun failureOf(dir: FilePath): String? = failureOf(dir.path)

    internal fun failureOf(dir: java.nio.file.Path): String? {
        val build = GradleBuilds.buildOf(dir)
        return build?.failure?.let {
            val why = if (build.madeInPart) "Gradle could not make all the files the code is compiled against" else "Gradle could not read the build, so its files are analysed as it last was"
            "$why: ${it.lineSequence().first()}"
        }
            ?: build?.model?.failures?.firstOrNull()?.let { "Gradle could not resolve all of ${it.lineSequence().first()}" }
            ?: build?.model?.let(ditto.ide.code.kotlin.CompilerPlugins::leftOutOf)
    }
}

/** [BuildModels] on the JVM: [GradleBuilds], for the native program. */
class JvmBuildModels : BuildModels {
    override suspend fun open(dir: String) {
        val path = java.nio.file.Path.of(dir)
        ditto.ide.code.kotlin.KotlinParsing.prepare()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { GradleBuilds.buildOf(path) }
    }

    override suspend fun buildFileShown(file: String) = GradleBuilds.shown(java.nio.file.Path.of(file))

    override suspend fun next(revision: Long): Long = GradleBuilds.revisions.first { it > revision }

    override suspend fun codeRoots(): Map<String, Boolean> = GradleBuilds.codeRoots().mapKeys { it.key.toString() }

    override suspend fun failureOf(dir: String): String? = ProjectBuilds.failureOf(java.nio.file.Path.of(dir))

    override suspend fun javaContext(file: String): String = JavaContexts.of(java.nio.file.Path.of(file))
}
