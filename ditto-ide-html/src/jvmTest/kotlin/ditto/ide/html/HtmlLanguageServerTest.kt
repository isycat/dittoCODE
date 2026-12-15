package ditto.ide.html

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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** vscode-html-language-server as the editor reaches it, through the protocol alone: hover, completion, outline and problems, of the page and of its CSS. */
class HtmlLanguageServerTest {
    @Test
    fun theServerAnswersThePageAndItsStyle(): Unit = runBlocking {
        Assumptions.assumeTrue(findProgram("vscode-html-language-server") != null, "vscode-html-language-server")
        val dir = Files.createTempDirectory("html-server")
        val servers = LanguageServers(HtmlLanguageServer)
        try {
            val page = dir.resolve("index.html")
            val source = "<!DOCTYPE html>\n<html>\n<head>\n<style>\nbody { colr: red; col }\n</style>\n</head>\n<body>\n<section id=\"main\"><p>Hi</p></section>\n<\n</body>\n</html>\n"
            Files.writeString(page, source)
            val file = page.filePath
            val server = assertNotNull(servers.startIn(dir.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            server.opened(file, source)
            val problems = withTimeout(60_000) { server.problems(file).first { found -> found.any { it.start.line == 4 } } }
            assertTrue(problems.any { "colr" in it.message }, "the style's problems: " + problems.joinToString { it.message })
            val hover = withTimeout(60_000) {
                var said: String? = null
                while (said == null) { said = server.hover(file, Place(8, 2)); if (said == null) delay(200) }
                said
            }
            assertTrue("section" in hover.lowercase(), hover)
            val tags = server.completion(file, Place(9, 1)).map { it.label }
            assertTrue("div" in tags && "p" in tags, "tags: $tags")
            val properties = server.completion(file, Place(4, 21)).map { it.label }
            assertTrue("color" in properties, "the style's properties: $properties")
            val names = server.outline(file).map { it.name }
            assertTrue(names.any { it.startsWith("section") }, "outline: $names")
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }
}
