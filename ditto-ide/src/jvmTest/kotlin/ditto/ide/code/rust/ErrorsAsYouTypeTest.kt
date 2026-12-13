package ditto.ide.code.rust

import toolkit.files.filePath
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
 * A type error shows as it is typed, before any save, as RustRover shows it: rust-analyzer's own reading, asked for once
 * the workspace (its build scripts too) is loaded. The text typed is never on disk, so `cargo check` cannot report it.
 * Every toolchain's rust-analyzer up to 1.100.1 gave none once build scripts had run; the one dittoCODE ships does. A
 * file opened before the workspace loaded gets its reading too, at rust-analyzer's refresh, with no edit.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ErrorsAsYouTypeTest {
    private lateinit var dir: Path
    private lateinit var lib: Path
    private lateinit var server: RustAnalyzer.Server

    // An error on line 2 from the start: rust-analyzer reads it once the workspace is loaded, with no edit.
    private val source = "pub fn one() -> u32 {\n    \"one\"\n}\n"

    @BeforeAll
    fun start() {
        Assumptions.assumeTrue(RustAnalyzer.command(Path.of(".").filePath) != null, "a rust-analyzer: the one dittoCODE ships (the build gives it), else the toolchain's")
        dir = Files.createTempDirectory("rust-typed")
        Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"typed\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n[dependencies]\n")
        Files.createDirectories(dir.resolve("src"))
        lib = dir.resolve("src/lib.rs")
        Files.writeString(lib, source)
        server = runBlocking { RustAnalyzer.start(lib.filePath)!! }
        kotlin.test.assertTrue(runBlocking { server.started() }, RustAnalyzer.failure(lib.filePath) ?: "started")
        server.opened(lib.filePath, source)
    }

    @AfterAll
    fun stop() {
        if (::server.isInitialized) server.close()
        if (::dir.isInitialized) dir.toFile().deleteRecursively()
    }

    @Test
    fun aTypeErrorShowsAsItIsTypedBeforeAnySave(): Unit = runBlocking {
        withTimeout(120_000) { server.loaded.first { it } }
        // Opened before the workspace loaded: its own reading arrives as the workspace has loaded, with no edit.
        val opened = withTimeoutOrNull(60_000) { while ("asked lib.rs v1: 1 errors" !in server.notes()) kotlinx.coroutines.delay(20); true }
        assertNotNull(opened, "rust-analyzer's reading of the file as opened never arrived\n${server.notes()}")
        server.changed(lib.filePath, TextChange(Place(3, 0), "", "\npub fn two() -> u32 {\n    \"two\"\n}\n"))
        val found = withTimeoutOrNull(60_000) { server.problems(lib.filePath).first { problems -> problems.any { it.error && it.start.line == 5 } } }
        assertNotNull(found, "no error as typed: ${server.problems(lib.filePath).value.joinToString { "${it.start}: ${it.message}" }}\n${server.notes()}")
    }
}
