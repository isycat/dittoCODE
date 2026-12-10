package ditto.ide.code.kotlin

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A module's Java, read as the compiler reads it from its sources: every top-level class of a file, whatever the file's
 * name, as javac compiles the sources together and IntelliJ resolves them (`Circle` in `Shapes.java`).
 */
class KotlinJavaSourcesTest {
    private val stdlib = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
        .first { it.name.matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }

    @Test
    fun aSecondClassInAFileResolves() {
        val root = Files.createTempDirectory("ditto-java-sources").toFile()
        try {
            File(root, "shapes").mkdirs()
            File(root, "shapes/Shapes.java").writeText("package shapes;\n\npublic class Shapes {}\n\nclass Circle {\n    static String name() { return \"circle\"; }\n}\n")
            File(root, "shapes/Square.java").writeText("package shapes;\n\npublic class Square {}\n")
            KotlinAnalysis(listOf(stdlib), javaSources = listOf(root)).use { analysis ->
                val source = KotlinAnalysis.Source("Use.kt", "package shapes\n\nfun names() = listOf(Circle.name(), Shapes().toString(), Square().toString())\n")
                val errors = analysis.checkModule(listOf(source)).first().filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }
                assertEquals(emptyList(), errors.map { it.name }, errors.joinToString { it.message })
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theScanIsKeptInTheProjectsCache() {
        val project = Files.createTempDirectory("ditto-java-types")
        val keptIn = KotlinColouring.keptIn
        KotlinColouring.keptIn = { if (it.startsWith(project)) project else null }
        try {
            val root = project.resolve("src/main/java").toFile().apply { mkdirs() }
            val shapes = File(root, "Shapes.java").apply { writeText("public class Shapes {}\nclass Circle {}\n") }
            val square = File(root, "Square.java").apply { writeText("public class Square {}\n") }
            assertEquals(listOf(shapes), JavaFileTypes.othersNamed(listOf(root)))
            // A file changed is read again.
            square.writeText("public class Square {}\nclass Corner {}\n")
            assertEquals(setOf(shapes, square), JavaFileTypes.othersNamed(listOf(root)).toSet())
            // Read from the project's cache, as a process started again does: a file of the same size and time of change is not read.
            val time = shapes.lastModified()
            shapes.writeText("public class Shapes {}\nclass Shapes {}\n").also { shapes.setLastModified(time) }
            JavaFileTypes.forget()
            assertEquals(setOf(shapes, square), JavaFileTypes.othersNamed(listOf(root)).toSet())
            assertEquals(1L, Files.list(project.resolve(".${toolkit.files.Product.id}/cache/java-types")).use { it.count() })
        } finally {
            KotlinColouring.keptIn = keptIn
            JavaFileTypes.forget()
            project.toFile().deleteRecursively()
        }
    }

    @Test
    fun theScanFindsTopLevelTypesAlone() {
        val source = """
            package shapes;
            // class Comment {}
            /* interface Block {} */
            @Deprecated(since = "class Text {")
            public class Shapes {
                class Nested {}
                Object o = Shapes.class;
                String s = ${"\"\"\""}
                    }}} enum Inside {}
                    ${"\"\"\""};
                char c = '{';
            }
            final class Circle {}
            @interface Marks {}
            sealed interface Shape permits Circle {}
            enum Kind { ROUND }
            record Point(int x, int y) {}
        """.trimIndent()
        assertEquals(listOf("Shapes", "Circle", "Marks", "Shape", "Kind", "Point"), JavaFileTypes.topLevelTypes(source))
    }
}
