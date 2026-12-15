package ditto.ide.go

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

/** gopls as the editor reaches it, through the protocol alone: its problems, hover, definition, completion, outline and usages, as the module's analysis asks for them. */
class GoplsServerTest {
    @Test
    fun theServerAnswersEveryFeature() = runBlocking {
        Assumptions.assumeTrue(findProgram("gopls") != null, "gopls")
        val dir = Files.createTempDirectory("go-server")
        val servers = LanguageServers(Gopls)
        try {
            Files.writeString(dir.resolve("go.mod"), "module fixture\n\ngo 1.21\n")
            val main = dir.resolve("main.go")
            Files.createDirectories(main.parent)
            val source = "package main\n\n// addOne adds one.\nfunc addOne(x int) int {\n\treturn x + 1\n}\n\nfunc main() {\n\ttotal := addOne(2)\n\tvar wrong int = \"text\"\n\t_ = total\n\t_ = wrong\n}\n"
            Files.writeString(main, source)
            val file = main.filePath
            val server = assertNotNull(servers.startIn(dir.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            server.opened(file, source)
            val problems = withTimeout(180_000) { server.problems(file).first { found -> found.any { it.start.line == 9 } } }
            assertTrue(problems.any { it.start.line == 9 }, problems.joinToString { "${it.start}: ${it.message}" })
            // Asked again until the server has read the project, as hover answers after that.
            val hover = withTimeout(180_000) {
                var said: String? = null
                while (said == null) { said = server.hover(file, Place(8, 12)); if (said == null) delay(200) }
                said
            }
            assertTrue("func addOne(x int) int" in hover, hover)
            assertEquals(Place(3, 5), server.definition(file, Place(8, 12))?.place)
            val labels = server.completion(file, Place(8, 17)).map { it.label }
            assertTrue(labels.any { "addOne" in it }, "completion: $labels")
            val names = server.outline(file).map { it.name }
            assertTrue(names.containsAll(listOf("addOne", "main")), "outline: $names")
            assertEquals(2, server.references(file, Place(3, 5), declaration = true).size)
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }
}
