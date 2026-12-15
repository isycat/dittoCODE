package ditto.ide.shell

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

/** bash-language-server as the editor reaches it, through the protocol alone: its problems, hover, definition, completion, outline and usages, as the module's analysis asks for them. */
class BashLanguageServerServerTest {
    @Test
    fun theServerAnswersEveryFeature() = runBlocking {
        Assumptions.assumeTrue(findProgram("bash-language-server") != null, "bash-language-server")
        val dir = Files.createTempDirectory("shell-server")
        val servers = LanguageServers(BashLanguageServer)
        try {
            val main = dir.resolve("a.sh")
            Files.createDirectories(main.parent)
            val source = "#!/usr/bin/env bash\nfor f in \$(ls); do echo \$f; done\ngreet() {\n    echo \"hello \$1\"\n}\n\ngreet world\n"
            Files.writeString(main, source)
            val file = main.filePath
            val server = assertNotNull(servers.startIn(dir.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            server.opened(file, source)
            val problems = withTimeout(180_000) { server.problems(file).first { found -> found.any { it.start.line == 1 } } }
            assertTrue(problems.any { it.start.line == 1 }, problems.joinToString { "${it.start}: ${it.message}" })
            // Asked again until the server has read the project, as hover answers after that.
            val hover = withTimeout(180_000) {
                var said: String? = null
                while (said == null) { said = server.hover(file, Place(6, 2)); if (said == null) delay(200) }
                said
            }
            assertTrue("greet" in hover, hover)
            assertEquals(Place(2, 0), server.definition(file, Place(6, 2))?.place)
            val labels = server.completion(file, Place(6, 5)).map { it.label }
            assertTrue(labels.any { "greet" in it }, "completion: $labels")
            val names = server.outline(file).map { it.name }
            assertTrue(names.containsAll(listOf("greet")), "outline: $names")
            assertEquals(2, server.references(file, Place(2, 0), declaration = true).size)
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }
}
