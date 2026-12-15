package ditto.ide.lsp

import ditto.ide.code.Place
import ditto.ide.code.ProgramFormatter
import ditto.ide.code.Programs
import ditto.ide.code.rust.RustAnalyzer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A language server reached as any language's would be, with nothing of its language's own ([LanguageServers] over a
 * plain [ServerKind]): rust-analyzer here, as the server the build has. Its problems, hover, definition, completion and
 * outline come through the protocol alone. And a formatter that is a program ([ProgramFormatter]).
 */
class LanguageServersTest {
    private val kind = object : ServerKind {
        override val name = "rust-analyzer"
        override fun languageId(file: FilePath) = "rust"
        override fun command(root: FilePath) = RustAnalyzer.command(root)?.let { listOf(it) }
    }

    @Test
    fun aServerNamedByItsKindAloneAnswersEveryFeature() = runBlocking {
        Assumptions.assumeTrue(RustAnalyzer.command(java.nio.file.Path.of(".").filePath) != null, "a rust-analyzer")
        val dir = Files.createTempDirectory("lsp-fixture")
        val servers = LanguageServers(kind)
        try {
            Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"fixture\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
            Files.createDirectories(dir.resolve("src"))
            val main = dir.resolve("src/main.rs")
            val source = "/// Adds one.\nfn add_one(x: i32) -> i32 {\n    x + 1\n}\n\nfn main() {\n    let total = add_one(2);\n    let wrong: i32 = \"text\";\n}\n"
            Files.writeString(main, source)
            val file = main.filePath
            val server = assertNotNull(servers.startIn(dir.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            assertEquals(server, servers.runningIn(dir.filePath))
            server.opened(file, source)
            // Its problems as it publishes them or as they are asked of it, once it has read the package: waited on, not slept.
            val problems = withTimeout(120_000) { server.problems(file).first { found -> found.any { it.error } } }
            assertEquals(7, problems.first { it.error }.start.line, problems.joinToString { "${it.start}: ${it.message}" })
            // Hover answers once it has read the standard library, which it does not report to a plain client: asked again until it does.
            val hover = withTimeout(120_000) {
                var said: String? = null
                while (said == null) { said = server.hover(file, Place(6, 18)); if (said == null) delay(100) }
                said
            }
            assertTrue("fn add_one(x: i32) -> i32" in hover, hover)
            assertEquals(Place(1, 3), server.definition(file, Place(6, 18))?.place)
            assertTrue(server.completion(file, Place(6, 18)).any { it.label.startsWith("add_one") })
            assertEquals(listOf("add_one", "main"), server.outline(file).map { it.name })
            assertEquals(2, server.references(file, Place(1, 3), declaration = true).size)
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun aProgramFormatsTheTextOnItsInput() {
        Assumptions.assumeTrue(Programs.run(listOf(Programs.tool("gofmt")), null, input = ByteArray(0)) != null, "gofmt")
        val gofmt = ProgramFormatter("gofmt") { _, _ -> listOf("gofmt") }
        assertEquals("package main\n\nfunc main() {\n}\n", gofmt.format("package main\nfunc  main(){\n}\n", null, "\t").getOrThrow())
        val broken = gofmt.format("package main\nfunc main( {\n", null, "\t")
        assertTrue(broken.isFailure)
        assertTrue("expected" in gofmt.reason(broken.exceptionOrNull()!!), gofmt.reason(broken.exceptionOrNull()!!))
    }
}
