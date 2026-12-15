package ditto.ide.cpp

import ditto.ide.code.Place
import ditto.ide.code.findProgram
import ditto.ide.lsp.LanguageServers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import toolkit.files.filePath
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** clangd as the editor reaches it, through the protocol alone: its problems, hover, definition, completion, outline and usages, as the module's analysis asks for them. */
class ClangdCppServerTest {
    @Test
    fun theServerAnswersEveryFeature() = runBlocking {
        Assumptions.assumeTrue(findProgram("clangd") != null, "clangd")
        val dir = Files.createTempDirectory("cpp-server")
        val servers = LanguageServers(ClangdCpp)
        try {
            val main = dir.resolve("main.cpp")
            Files.createDirectories(main.parent)
            val source = "// adds one\nint add_one(int x) {\n    return x + 1;\n}\n\nint main() {\n    int total = add_one(2);\n    int wrong = undefined_name;\n    return total + wrong;\n}\n"
            Files.writeString(main, source)
            val file = main.filePath
            val server = assertNotNull(servers.startIn(dir.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            server.opened(file, source)
            val problems = withTimeout(180_000) { server.problems(file).first { found -> found.any { it.start.line == 7 } } }
            assertTrue(problems.any { it.start.line == 7 }, problems.joinToString { "${it.start}: ${it.message}" })
            // Asked again until the server has read the project, as hover answers after that.
            val hover = withTimeout(180_000) {
                var said: String? = null
                while (said == null) { said = server.hover(file, Place(6, 17)); if (said == null) delay(200) }
                said
            }
            assertTrue("add_one" in hover, hover)
            assertEquals(Place(1, 4), server.definition(file, Place(6, 17))?.place)
            val labels = server.completion(file, Place(6, 22)).map { it.label }
            assertTrue(labels.any { "add_one" in it }, "completion: $labels")
            val names = server.outline(file).map { it.name }
            assertTrue(names.containsAll(listOf("add_one", "main")), "outline: $names")
            assertEquals(2, server.references(file, Place(1, 4), declaration = true).size)
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }
}
