package ditto.ide.java

import ditto.ide.code.Place
import ditto.ide.lsp.LanguageServerClient
import ditto.ide.lsp.LanguageServers
import ditto.ide.lsp.Problem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The javac server as the editor reaches it, through the protocol alone. */
class JavaServerTest {
    private val shapes = """
        package demo;

        /** Shapes. */
        public class Shapes {
            /** A side's square. */
            public static int area(int side) {
                return side * side;
            }
        }
    """.trimIndent()

    private val main = """
        package demo;

        public class Main {
            public static void main(String[] args) {
                int total = Shapes.area(2) + Shapes.area(3);
                String wrong = total;
            }
        }
    """.trimIndent()

    private fun project(test: suspend (Path, LanguageServers) -> Unit) {
        val dir = Files.createTempDirectory("java-server")
        val servers = LanguageServers(JavaServer, client = ::JavaServerClient)
        try {
            dir.resolve("demo").createDirectories()
            dir.resolve("demo/Shapes.java").writeText(shapes)
            dir.resolve("demo/Main.java").writeText(main)
            runBlocking { withTimeout(120_000) { test(dir, servers) } }
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }

    private suspend fun LanguageServerClient.problemsOnce(file: FilePath, found: (List<Problem>) -> Boolean): List<Problem> =
        problems(file).first(found)

    @Test
    fun aFileOfNoBuildIsCheckedAndReadByJavac() = project { dir, servers ->
        val file = dir.resolve("demo/Main.java").filePath
        val shapesFile = dir.resolve("demo/Shapes.java").filePath
        val server = assertNotNull(servers.startIn(dir.filePath))
        assertTrue(server.started(), server.failure ?: "started")
        server.opened(file, main)
        val problems = server.problemsOnce(file) { it.isNotEmpty() }
        assertEquals(listOf(5), problems.map { it.start.line }, problems.joinToString { it.message })
        assertTrue("incompatible types" in problems.single().message, problems.single().message)

        val call = Place(4, 30)
        assertEquals(shapesFile, server.definition(file, call)?.file)
        assertEquals(Place(5, 22), server.definition(file, call)?.place)
        val hover = assertNotNull(server.hover(file, call))
        assertTrue("area" in hover && "square" in hover, hover)
        assertEquals(listOf("Main", "main"), server.outline(file).flatMap { type -> listOf(type.name) + type.children.map { it.name } })
        val uses = server.references(file, call)
        assertEquals(listOf(4, 4), uses.map { it.start.line }, "uses: ${uses.map { it.file.name to it.start }}")
        server.opened(shapesFile, shapes)
        // Asked again until it has been told what the file is compiled with.
        var from = server.references(shapesFile, Place(5, 23))
        while (from.isEmpty()) { delay(100); from = server.references(shapesFile, Place(5, 23)) }
        assertEquals(2, from.size, "from the declaration, in another file")

        // Fixed as typed, the problem goes.
        server.changed(file, ditto.ide.code.TextChange(Place(5, 8), "String", "int"))
        server.problemsOnce(file) { it.isEmpty() }
    }

    @Test
    fun aNameOfTheKotlinBesideIsNotCalledWrongAndAnUnreadBuildChecksSyntaxAlone() = project { dir, servers ->
        val file = dir.resolve("demo/Uses.java").filePath
        val text = "package demo;\n\nclass Uses {\n    Object made = new FromKotlin();\n    Object missing = new Missing();\n}\n"
        dir.resolve("demo/Uses.java").writeText(text)
        dir.resolve("demo/FromKotlin.kt").writeText("package demo\n\nclass FromKotlin\n")
        val server = assertNotNull(servers.startIn(dir.filePath))
        assertTrue(server.started(), server.failure ?: "started")
        server.opened(file, text)
        // Its context is read as of a file of no build; told the Kotlin beside it, its name is not Java's mistake.
        server.problemsOnce(file) { found -> found.map { it.start.line } == listOf(3, 4) }
        server.tell(file, full = true, roots = listOf(dir), kotlin = listOf(dir))
        server.problemsOnce(file) { found -> found.map { it.start.line } == listOf(4) }
        // Where the build is not read, names are not known, so none is called wrong.
        server.tell(file, full = false, roots = emptyList(), kotlin = emptyList())
        server.problemsOnce(file) { it.isEmpty() }
    }

    private fun LanguageServerClient.tell(file: FilePath, full: Boolean, roots: List<Path>, kotlin: List<Path>) {
        fun list(paths: List<Path>) = JsonArray(paths.map { JsonPrimitive(it.toString()) })
        (this as JavaServerClient).told(file, buildJsonObject {
            put("full", full)
            put("sources", list(roots))
            put("search", list(roots))
            put("kotlin", list(kotlin))
        })
    }
}
