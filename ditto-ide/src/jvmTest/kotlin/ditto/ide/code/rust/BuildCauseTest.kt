package ditto.ide.code.rust

import toolkit.files.filePath
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A Rust build that cannot run is said by its one cause, as a terminal says it, and the errors that follow from it are
 * not shown: a build script that fails, a manifest Cargo cannot read, a toolchain older than a package needs.
 */
class BuildCauseTest {
    @Test
    fun aBuildScriptThatFailsIsTheOneCauseAndNoErrorFollows(): Unit = runBlocking {
        Assumptions.assumeTrue(RustAnalyzer.command(Path.of(".").filePath) != null, "a rust-analyzer: the one dittoCODE ships (the build gives it), else the toolchain's")
        // Its real path: Cargo names the directory as it was started in it (Windows' temporary directory may be a short `NAME~1`).
        val dir = Files.createTempDirectory("rust-cause").toRealPath()
        try {
            Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"cause\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
            Files.writeString(dir.resolve("build.rs"), "fn main() { panic!(\"this crate builds only for Android\"); }\n")
            Files.createDirectories(dir.resolve("src"))
            val lib = dir.resolve("src/lib.rs")
            // An error that cannot be confirmed: the compiler never reaches the crate.
            val source = "pub fn one() -> u32 { \"one\" }\n"
            Files.writeString(lib, source)
            RustAnalyzer.start(lib.filePath)!!.use { server ->
                assertTrue(server.started(), RustAnalyzer.failure(lib.filePath) ?: "started")
                server.opened(lib.filePath, source)
                val cause = withTimeout(120_000) { server.cause.first { it != null } }!!
                assertEquals("failed to run custom build command for `cause v0.1.0 ($dir)`: this crate builds only for Android", cause, server.notes())
                withTimeout(60_000) { while ("asked lib.rs v1" !in server.notes()) kotlinx.coroutines.delay(20) }
                assertEquals(emptyList(), server.problems(lib.filePath).value.filter { it.error }, server.notes())
                assertTrue(server.tell(cause))
                assertTrue(!server.tell(cause), "a cause is told once")
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun aCauseIsTheFirstErrorCargoPrints() {
        assertEquals(
            "rustc 1.97.0 is not supported by the following packages: ra_ap_vfs@0.0.358 requires rustc 1.98 ra_ap_vfs-notify@0.0.358 requires rustc 1.98",
            BuildCause.cause(
                """
                |error: rustc 1.97.0 is not supported by the following packages:
                |  ra_ap_vfs@0.0.358 requires rustc 1.98
                |  ra_ap_vfs@0.0.358 requires rustc 1.98
                |  ra_ap_vfs-notify@0.0.358 requires rustc 1.98
                |Either upgrade rustc or select compatible dependency versions with
                |`cargo update <name>@<current-ver> --precise <compatible-ver>`
                |""".trimMargin(),
            ),
        )
        assertEquals(
            "current package believes it's in a workspace when it's not: current: /w/examples/editor/Cargo.toml workspace: /w/Cargo.toml",
            BuildCause.cause(
                """
                |error: current package believes it's in a workspace when it's not:
                |current:   /w/examples/editor/Cargo.toml
                |workspace: /w/Cargo.toml
                |
                |this may be fixable by adding `examples/editor` to the `workspace.members` array of the manifest located at: /w/Cargo.toml
                |""".trimMargin(),
            ),
        )
        assertEquals(null, BuildCause.cause("    Checking cfg-if v1.0.0\n    Finished `dev` profile\n"))
    }
}
