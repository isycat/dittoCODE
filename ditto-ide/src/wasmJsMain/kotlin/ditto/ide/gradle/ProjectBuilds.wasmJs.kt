package ditto.ide.gradle

import toolkit.files.FilePath

actual object ProjectBuilds {
    actual fun inBuild(dir: FilePath): Boolean = false
    actual fun codeRootOf(dir: FilePath): CodeRoot? = null
    actual fun opened(dir: FilePath) = Unit
    actual fun buildFileShown(file: FilePath) = Unit
    actual val revision: Long = 0L
    actual suspend fun javaContext(file: FilePath): String? = null
    actual fun failureOf(dir: FilePath): String? = null
}
