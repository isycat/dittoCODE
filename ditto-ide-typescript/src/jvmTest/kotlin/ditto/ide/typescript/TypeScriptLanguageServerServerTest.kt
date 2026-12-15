package ditto.ide.typescript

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

/** typescript-language-server as the editor reaches it, through the protocol alone: its problems, hover, definition, completion, outline and usages, as the module's analysis asks for them. */
class TypeScriptLanguageServerServerTest {
    @Test
    fun theServerAnswersEveryFeature() = runBlocking {
        Assumptions.assumeTrue(findProgram("typescript-language-server") != null, "typescript-language-server")
        val dir = Files.createTempDirectory("typescript-server")
        val servers = LanguageServers(TypeScriptLanguageServer)
        try {
            Files.writeString(dir.resolve("tsconfig.json"), "{\"compilerOptions\": {\"strict\": true, \"target\": \"es2020\", \"module\": \"commonjs\"}, \"include\": [\"src\"]}\n")
            // The project has its TypeScript, as the server needs it: installed as `npm install` does; skipped where that cannot be.
            val npm = runCatching { ProcessBuilder("npm", "install", "--no-save", "--silent", "typescript@5").directory(dir.toFile()).redirectErrorStream(true).start().also { it.inputStream.readAllBytes() }.waitFor() }.getOrNull()
            Assumptions.assumeTrue(npm == 0, "npm install typescript@5")
            val main = dir.resolve("src/a.ts")
            Files.createDirectories(main.parent)
            val source = "/** Adds one. */\nexport function addOne(x: number): number {\n    return x + 1;\n}\n\nconst total = addOne(2);\nconst wrong: number = \"text\";\nexport { total, wrong };\n"
            Files.writeString(main, source)
            val file = main.filePath
            val server = assertNotNull(servers.startIn(dir.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            server.opened(file, source)
            val problems = withTimeout(180_000) { server.problems(file).first { found -> found.any { it.start.line == 6 } } }
            assertTrue(problems.any { it.start.line == 6 }, problems.joinToString { "${it.start}: ${it.message}" })
            // Asked again until the server has read the project, as hover answers after that.
            val hover = withTimeout(180_000) {
                var said: String? = null
                while (said == null) { said = server.hover(file, Place(5, 15)); if (said == null) delay(200) }
                said
            }
            assertTrue("addOne" in hover, hover)
            assertEquals(Place(1, 16), server.definition(file, Place(5, 15))?.place)
            val labels = server.completion(file, Place(5, 21)).map { it.label }
            assertTrue(labels.any { "addOne" in it }, "completion: $labels")
            val names = server.outline(file).map { it.name }
            assertTrue(names.containsAll(listOf("addOne")), "outline: $names")
            assertEquals(2, server.references(file, Place(1, 16), declaration = true).size)
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }
}
