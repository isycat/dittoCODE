package ditto.ide.code.kotlin

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name

/**
 * The Java of IntelliJ's test data: the files a case `X.kt` has beside it (`X.java`, `X.1.java`), which IntelliJ's test
 * project compiles with the case's Kotlin, read by the analysis as a module's Java sources are.
 */
internal object ConformanceJava {
    /** The Java files beside [case], sorted; none for most cases. */
    fun of(case: Path): List<Path> {
        val stem = case.name.substringBeforeLast('.')
        val pattern = Regex(Regex.escape(stem) + """(\.\d+)?\.java""")
        return Files.list(case.parent).use { files -> files.filter { pattern.matches(it.name) }.sorted().toList() }
    }

    /**
     * A Java source root of [files] alone, as their case's own: cases declare the same classes (`J`, `Named`), so each
     * has its own analysis and root. The files keep their names, as IntelliJ's test data has them: a file holds several
     * top-level classes, found as the compiler finds them (`J` in `X.java`). Deleted with the JVM.
     */
    fun root(files: List<Path>): List<java.io.File> {
        if (files.isEmpty()) return emptyList()
        val root = Files.createTempDirectory("ditto-conformance-java")
        root.toFile().deleteOnExit()
        for (file in files) Files.copy(file, root.resolve(file.name)).toFile().deleteOnExit()
        return listOf(root.toFile())
    }

    /**
     * The libraries IntelliJ's test project gives a case: the standard library, and [withJava], JetBrains' annotations
     * (`@NotNull`, `@Nullable`), which the standard library depends on.
     */
    fun classpath(withJava: Boolean): List<java.io.File> = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
        .filter { it.fileName.toString().matches(if (withJava) Regex("""(kotlin-stdlib|annotations)-\d.*\.jar""") else Regex("""kotlin-stdlib-\d.*\.jar""")) }
        .map { it.toFile() }
}
