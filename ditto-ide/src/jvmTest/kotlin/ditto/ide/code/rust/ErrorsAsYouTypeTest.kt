package ditto.ide.code.rust

import ditto.ide.code.Place
import ditto.ide.code.TextChange
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertNotNull

/**
 * A type error shows as it is typed, before any save, as RustRover shows it: rust-analyzer's own reading, published once
 * the workspace (its build scripts too) is loaded. The text typed is never on disk, so `cargo check` cannot report it.
 * Every toolchain's rust-analyzer up to 1.100.1 published none once build scripts had run; the one dittoCODE ships does.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ErrorsAsYouTypeTest {
    private lateinit var dir: Path
    private lateinit var lib: Path
    private lateinit var server: RustAnalyzer.Server

    private val source = "pub fn one() -> u32 {\n    1\n}\n"

    @BeforeAll
    fun start() {
        Assumptions.assumeTrue(RustAnalyzer.command(Path.of(".")) != null, "a rust-analyzer: the one dittoCODE ships (the build gives it), else the toolchain's")
        dir = Files.createTempDirectory("rust-typed")
        Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"typed\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n[dependencies]\n")
        Files.createDirectories(dir.resolve("src"))
        lib = dir.resolve("src/lib.rs")
        Files.writeString(lib, source)
        server = runBlocking { RustAnalyzer.start(lib)!! }
        kotlin.test.assertTrue(runBlocking { server.started() }, RustAnalyzer.failure(lib) ?: "started")
        server.opened(lib, source)
    }

    @AfterAll
    fun stop() {
        if (::server.isInitialized) server.close()
        if (::dir.isInitialized) dir.toFile().deleteRecursively()
    }

    @Test
    fun aTypeErrorShowsAsItIsTypedBeforeAnySave(): Unit = runBlocking {
        withTimeout(120_000) { server.loaded.first { it } }
        server.changed(lib, TextChange(Place(3, 0), "", "\npub fn two() -> u32 {\n    \"two\"\n}\n"))
        val found = withTimeoutOrNull(60_000) { server.problems(lib).first { problems -> problems.any { it.error && it.start.line == 5 } } }
        assertNotNull(found, "no error as typed: ${server.problems(lib).value.joinToString { "${it.start}: ${it.message}" }}\n${server.notes()}")
    }
}
