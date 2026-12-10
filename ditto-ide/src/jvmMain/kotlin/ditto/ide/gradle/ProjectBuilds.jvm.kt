package ditto.ide.gradle

import toolkit.files.FilePath
import toolkit.files.path

actual object ProjectBuilds {
    actual fun inBuild(dir: FilePath): Boolean = GradleBuilds.inBuild(dir.path)

    actual fun codeRootOf(dir: FilePath): CodeRoot? = GradleBuilds.codeRootOf(dir.path)

    actual fun prepareKotlin() = ditto.ide.code.kotlin.KotlinParsing.prepare()

    actual val revision: Long get() = GradleBuilds.revision

    // Else what the build could not resolve, read with the rest of it: its code is analysed without it.
    actual fun failureOf(dir: FilePath): String? {
        val build = GradleBuilds.buildOf(dir.path)
        return build?.failure?.let { "Gradle could not read the build, so its files are analysed as it last was: ${it.lineSequence().first()}" }
            ?: build?.model?.failures?.firstOrNull()?.let { "Gradle could not resolve all of ${it.lineSequence().first()}" }
    }
}
