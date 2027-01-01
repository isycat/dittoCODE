package ditto.ide.gradle

import ditto.ide.awaitFirstPicture
import ditto.ide.code.SharedState
import toolkit.files.FilePath
import toolkit.files.path

actual object ProjectBuilds {
    // What shows the revision is told here: the analysis knows of no interface.
    private val told = SharedState(GradleBuilds.revision)

    init {
        GradleBuilds.listen { told.update { maxOf(it, GradleBuilds.revision) } }
    }

    actual fun inBuild(dir: FilePath): Boolean = GradleBuilds.inBuild(dir.path)

    actual fun codeRootOf(dir: FilePath): CodeRoot? = GradleBuilds.codeRootOf(dir.path)

    // Its model is read as the file tree first asks for its source roots.
    actual fun opened(dir: FilePath) = ditto.ide.code.kotlin.KotlinParsing.prepare(::awaitFirstPicture)

    actual fun buildFileShown(file: FilePath) = GradleBuilds.shown(file.path)

    actual val revision: Long get() = maxOf(told.value, GradleBuilds.revision)

    actual suspend fun javaContext(file: FilePath): String? = JavaContexts.of(file.path)

    actual fun failureOf(dir: FilePath): String? = GradleBuilds.failureOf(dir.path)
}
