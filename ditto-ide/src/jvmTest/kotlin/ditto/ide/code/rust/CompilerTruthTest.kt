package ditto.ide.code.rust

import toolkit.files.filePath
import ditto.ide.code.Place
import ditto.ide.code.TextChange
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Rust's problems are the compiler's: an error of rust-analyzer's own reading that the compiler refutes (it compiles the
 * code clean) is not shown once a check has read the file, and stays hidden while its code is not edited. The fixture is
 * one rust-analyzer misreads (its 2026-12-07 release): a glob import's `None` where an explicit import of
 * `Option::None` wins, as in compost's X11 code. Left out where the toolchain has no rust-analyzer.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompilerTruthTest {
    private lateinit var dir: Path
    private lateinit var lib: Path
    private lateinit var server: RustAnalyzer.Server

    private val source = """
        |macro_rules! names {
        |    (${'$'}(${'$'}name:ident),*) => { #[derive(Clone, Copy)] pub enum Name { ${'$'}(${'$'}name),* } };
        |}
        |
        |mod names {
        |    names!(Some, None);
        |    pub(crate) use Name::*;
        |    // An explicit import wins over the glob's `None`.
        |    pub(crate) use core::option::Option::None;
        |}
        |
        |use names::*;
        |
        |pub fn first() -> Option<i32> {
        |    None
        |}
        |""".trimMargin()

    @BeforeAll
    fun start() {
        Assumptions.assumeTrue(RustAnalyzer.command(Path.of(".").filePath) != null, "a rust-analyzer: the one dittoCODE ships (the build gives it), else the toolchain's")
        dir = Files.createTempDirectory("rust-truth")
        Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"truth\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n[dependencies]\n")
        Files.createDirectories(dir.resolve("src"))
        lib = dir.resolve("src/lib.rs")
        Files.writeString(lib, source)
        server = runBlocking { RustAnalyzer.start(lib.filePath)!! }
        assertTrue(runBlocking { server.started() }, RustAnalyzer.failure(lib.filePath) ?: "started")
        server.opened(lib.filePath, source)
    }

    @AfterAll
    fun stop() {
        if (::server.isInitialized) server.close()
        if (::dir.isInitialized) dir.toFile().deleteRecursively()
    }

    private fun List<ditto.ide.lsp.Problem>.errorOn(line: Int) = any { it.error && it.start.line == line }

    private suspend fun noted(what: String) = withTimeout(120_000) { while (what !in server.notes()) kotlinx.coroutines.delay(20) }

    // What rust-analyzer published for a version of the text, before any was refuted: its errors.
    private fun misread(version: Int) = Regex("asked lib\\.rs v$version: (\\d+) errors").findAll(server.notes()).maxOfOrNull { it.groupValues[1].toInt() } ?: 0

    // Waits until rust-analyzer has published an error for a version of the text (it reads the code once loaded); false where it does not.
    private suspend fun erred(version: Int) = withTimeoutOrNull(60_000) { while (misread(version) == 0) kotlinx.coroutines.delay(20); true } ?: false

    @Test
    fun anErrorTheCompilerRefutesGoesOnceCheckedAndStaysGoneAfterAnEditElsewhere(): Unit = runBlocking {
        // Saved, `cargo check` runs and compiles it clean: rust-analyzer's error there was false.
        withTimeout(120_000) { server.loaded.first { it } }
        server.saved(lib.filePath)
        noted("check ended")
        assertTrue(erred(1), "rust-analyzer no longer misreads the fixture: find another it misreads\n${server.notes()}")
        // The save can end the check the load began before it compiled anything: the save's own is the one that says.
        noted("refuted by the compiler")
        val checked = server.problems(lib.filePath).value
        assertTrue(!checked.errorOn(14), "refuted error shown: ${checked.joinToString { "${it.start}: ${it.message}" }}\n${server.notes()}")

        // An edit on another line: rust-analyzer reads it again and errs again, on line 15 now; still refuted.
        server.changed(lib.filePath, TextChange(Place(0, 0), "", "// Names.\n"))
        assertTrue(erred(2), server.notes())
        val edited = server.problems(lib.filePath).value
        assertTrue(!edited.errorOn(15), "refuted error shown after an edit elsewhere: ${edited.joinToString { "${it.start}: ${it.message}" }}\n${server.notes()}")

        // Its own code edited (`None` typed again): the compiler has not read that, rust-analyzer's reading shows.
        server.changed(lib.filePath, TextChange(Place(15, 4), "None", "None"))
        assertTrue(erred(3), server.notes())
        // The reading is noted a moment before it is shown.
        val retyped = withTimeoutOrNull(10_000) { server.problems(lib.filePath).first { it.errorOn(15) } }.orEmpty()
        assertTrue(retyped.errorOn(15), "rust-analyzer's reading of edited code not shown\n${server.notes()}")
        assertEquals(1, retyped.count { it.error }, retyped.joinToString { "${it.start}: ${it.message}" })
    }
}
