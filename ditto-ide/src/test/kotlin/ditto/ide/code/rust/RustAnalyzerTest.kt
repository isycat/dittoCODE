package ditto.ide.code.rust

import ditto.ide.code.Place
import ditto.ide.code.TextChange
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Rust analysed by the toolchain's rust-analyzer, on a Cargo package made for the test: problems, hover, go to
 * definition and completion, as VS Code gets them. Left out where the toolchain has no rust-analyzer.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RustAnalyzerTest {
    private lateinit var dir: Path
    private lateinit var main: Path
    private lateinit var server: RustAnalyzer.Server

    private val source = """
        |/// Adds one to [x].
        |pub fn add_one(x: i32) -> i32 {
        |    x + 1
        |}
        |
        |fn main() {
        |    let total = add_one(2);
        |    println!("{total}");
        |    let wrong: i32 = "text";
        |}
        |""".trimMargin()

    @BeforeAll
    fun start() {
        val version = runCatching { ProcessBuilder(RustFormat.tool("rust-analyzer"), "--version").apply { environment()["RUSTUP_AUTO_INSTALL"] = "0" }.start().let { it.waitFor(); it.exitValue() } }.getOrDefault(-1)
        Assumptions.assumeTrue(version == 0, "the toolchain has rust-analyzer")
        dir = Files.createTempDirectory("rust-fixture")
        Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"fixture\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n[dependencies]\n")
        Files.createDirectories(dir.resolve("src"))
        main = dir.resolve("src/main.rs")
        Files.writeString(main, source)
        server = runBlocking { RustAnalyzer.start(main)!! }
        assertTrue(runBlocking { server.started() }, RustAnalyzer.failure(main) ?: "started")
        server.opened(main, source)
    }

    @AfterAll
    fun stop() {
        if (::server.isInitialized) server.close()
        if (::dir.isInitialized) dir.toFile().deleteRecursively()
    }

    @Test
    fun theWorkspaceIsTheCargoPackage() {
        assertEquals(dir.toRealPath(), RustAnalyzer.workspaceOf(main)!!.toRealPath())
    }

    @Test
    fun problemsHoverDefinitionAndCompletion() = runBlocking {
        // rust-analyzer reads the workspace (Cargo's metadata, the standard library) before it answers: waited on, not slept.
        val problems = withTimeout(120_000) { server.problems(main).first { found -> found.any { it.error } } }
        val mismatch = problems.first { it.error }
        assertEquals(8, mismatch.start.line, problems.joinToString { "${it.start}: ${it.message}" })
        assertTrue("mismatched types" in mismatch.message || "expected i32" in mismatch.message, mismatch.message)

        withTimeout(120_000) { server.loaded.first { it } }
        val hover = assertNotNull(server.hover(main, Place(6, 18)))
        assertTrue("fn add_one(x: i32) -> i32" in hover, hover)
        assertTrue("Adds one" in hover, hover)

        val definition = assertNotNull(server.definition(main, Place(6, 18)))
        assertEquals(main.toRealPath(), definition.file.toRealPath())
        assertEquals(Place(1, 7), definition.place)

        // An edit, then completion where it was typed.
        server.changed(main, TextChange(Place(7, 0), "", "    add_\n"))
        val offers = server.completion(main, Place(7, 8))
        assertTrue(offers.any { it.label.startsWith("add_one") }, offers.take(10).joinToString { it.label })
    }
}
