package ditto.ide.gradle

import toolkit.files.FilePath

// Builds are read on the JVM; natively, from the worker (IDE-NATIVE-START-d), none until then.
actual object ProjectBuilds {
    actual fun inBuild(dir: FilePath): Boolean = false

    actual fun codeRootOf(dir: FilePath): CodeRoot? = null

    actual fun prepareKotlin() = Unit

    actual val revision: Long get() = 0

    actual fun failureOf(dir: FilePath): String? = null
}
