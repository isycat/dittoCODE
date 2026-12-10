package ditto.ide.module

import ditto.ide.Disk
import toolkit.files.FilePath

/**
 * The directory to open for a source file opened by itself: its build's root, where the file's path shows a standard
 * build layout, else null (the file's own directory opens, as before). Each layout is read from the path and the build
 * files beside it alone, never by running a build tool:
 *
 * | Language                        | In the path                                        | Root                                                                  |
 * |---------------------------------|----------------------------------------------------|-----------------------------------------------------------------------|
 * | Kotlin, Java, Groovy, Scala     | `<module>/src/<set>/<kotlin, java, groovy, scala>/` | Gradle: the nearest directory above `<module>` (itself first) with a settings file, else the nearest with a build file. Maven: the topmost of the unbroken run of directories with a `pom.xml` |
 * | Rust (`.rs`)                    | `<crate>/<src, tests, benches, examples>/` with `<crate>/Cargo.toml` | The topmost directory above with a `Cargo.toml` that declares `[workspace]`, else `<crate>` |
 * | Go (`.go`)                      | a directory above with `go.mod`                    | The nearest directory with `go.work`, else the one with `go.mod`      |
 * | JavaScript, TypeScript          | `<package>/<src, test, tests>/` with `<package>/package.json` | `<package>`                                                  |
 * | Python (`.py`)                  | `<project>/<src, tests>/` with `<project>/pyproject.toml` | `<project>`                                                     |
 *
 * A Gradle module with no build file of its own goes up to the directory that has one.
 */
object ProjectRoot {
    fun of(file: FilePath): FilePath? {
        val path = file
        val name = path.name.takeIf { it.isNotEmpty() } ?: return null
        val extension = name.substringAfterLast('.', "")
        return when (extension) {
            "kt", "kts", "java", "groovy", "scala" -> jvm(path)
            "rs" -> cargo(path)
            "go" -> go(path)
            "js", "jsx", "mjs", "cjs", "ts", "tsx", "mts", "cts" -> beside(path, "package.json", NODE_DIRECTORIES)
            "py" -> beside(path, "pyproject.toml", PYTHON_DIRECTORIES)
            else -> null
        }
    }

    /** The module of `<module>/src/<set>/<language>/...`, then its Gradle or Maven build's root. */
    private fun jvm(file: FilePath): FilePath? {
        val dirs = ancestors(file)
        val module = dirs.firstOrNull { dir ->
            dir.name in JVM_LANGUAGES && dir.parent?.parent?.name == "src"
        }?.parent?.parent?.parent ?: return null
        val above = ancestors(module, includingSelf = true)
        above.firstOrNull { dir -> GRADLE_SETTINGS.any { Disk.isFile(dir.resolve(it)) } }?.let { return it }
        above.firstOrNull { dir -> GRADLE_BUILDS.any { Disk.isFile(dir.resolve(it)) } }?.let { return it }
        if (Disk.isFile(module.resolve("pom.xml"))) return above.takeWhile { Disk.isFile(it.resolve("pom.xml")) }.last()
        return null
    }

    /** The crate whose `src`, `tests`, `benches` or `examples` holds the file, then its workspace's root. */
    private fun cargo(file: FilePath): FilePath? {
        val crate = ancestors(file).firstOrNull { dir ->
            dir.name in CARGO_DIRECTORIES && Disk.isFile(dir.parent?.resolve("Cargo.toml") ?: return@firstOrNull false)
        }?.parent ?: return null
        val workspace = ancestors(crate, includingSelf = true).lastOrNull { dir ->
            val manifest = dir.resolve("Cargo.toml")
            Disk.isFile(manifest) && Disk.text(manifest)?.lines()?.any { it.trim() == "[workspace]" } == true
        }
        return workspace ?: crate
    }

    private fun go(file: FilePath): FilePath? {
        val dirs = ancestors(file)
        return dirs.firstOrNull { Disk.isFile(it.resolve("go.work")) } ?: dirs.firstOrNull { Disk.isFile(it.resolve("go.mod")) }
    }

    /** The directory with [manifest] whose child named one of [sources] holds the file. */
    private fun beside(file: FilePath, manifest: String, sources: Set<String>): FilePath? = ancestors(file).firstOrNull { dir ->
        dir.name in sources && Disk.isFile(dir.parent?.resolve(manifest) ?: return@firstOrNull false)
    }?.parent

    /** [path]'s directories, nearest first: [path] itself where [includingSelf], else from its parent. */
    private fun ancestors(path: FilePath, includingSelf: Boolean = false): List<FilePath> =
        generateSequence(if (includingSelf) path else path.parent) { it.parent }.toList()

    private val JVM_LANGUAGES = setOf("kotlin", "java", "groovy", "scala")
    private val GRADLE_SETTINGS = listOf("settings.gradle.kts", "settings.gradle")
    private val GRADLE_BUILDS = listOf("build.gradle.kts", "build.gradle")
    private val CARGO_DIRECTORIES = setOf("src", "tests", "benches", "examples")
    private val NODE_DIRECTORIES = setOf("src", "test", "tests")
    private val PYTHON_DIRECTORIES = setOf("src", "tests")
}
