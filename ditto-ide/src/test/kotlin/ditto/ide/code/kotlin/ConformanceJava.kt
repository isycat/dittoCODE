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
     * has its own analysis and root. Each top-level type is written to a file of its own name, as javac lays a source
     * root out and as the compiler's Java finder looks a class up (`J` in `J.java`); IntelliJ's test project indexes every
     * file, whatever its name. Deleted with the JVM.
     */
    fun root(files: List<Path>): List<java.io.File> {
        if (files.isEmpty()) return emptyList()
        val root = Files.createTempDirectory("ditto-conformance-java")
        root.toFile().deleteOnExit()
        for (file in files) for ((name, text) in types(Files.readString(file))) {
            Files.writeString(root.resolve("$name.java"), text).toFile().deleteOnExit()
        }
        return listOf(root.toFile())
    }

    /** The top-level types of [source], a test case's Java (no braces in its strings or comments), each by name with the file's imports. */
    private fun types(source: String): List<Pair<String, String>> {
        val lines = source.replace("\r\n", "\n").lines()
        val head = lines.filter { it.startsWith("import ") || it.startsWith("package ") }.joinToString("\n")
        val types = ArrayList<Pair<String, String>>()
        val body = lines.filterNot { it.startsWith("import ") || it.startsWith("package ") }.joinToString("\n")
        var depth = 0
        var start = 0
        for ((i, c) in body.withIndex()) {
            if (c == '{') depth++
            if (c == '}' && --depth == 0) {
                val type = body.substring(start, i + 1)
                val name = Regex("""\b(?:class|interface|enum|record)\s+(\w+)""").find(type)!!.groupValues[1]
                types += name to "$head\n\n${type.trim()}\n"
                start = i + 1
            }
        }
        return types
    }

    /**
     * The libraries IntelliJ's test project gives a case: the standard library, and [withJava], JetBrains' annotations
     * (`@NotNull`, `@Nullable`), which the standard library depends on.
     */
    fun classpath(withJava: Boolean): List<java.io.File> = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
        .filter { it.fileName.toString().matches(if (withJava) Regex("""(kotlin-stdlib|annotations)-\d.*\.jar""") else Regex("""kotlin-stdlib-\d.*\.jar""")) }
        .map { it.toFile() }
}
