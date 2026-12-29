package ditto.ide.code

import toolkit.files.filePath
import ditto.ide.code.rust.RustFormat
import org.junit.jupiter.api.Assumptions
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * rustfmt as dittoCODE runs it, as rust-analyzer runs it for VS Code: the toolchain's own, in the file's directory, told the
 * edition of the crate the file is in. Needs rustfmt (`rustup component add rustfmt`).
 */
class RustFormatTest {
    private fun assumeRustfmt() = Assumptions.assumeTrue(File(Programs.tool("rustfmt")).isFile, "needs rustfmt")

    private fun withDirectory(block: (Path) -> Unit) {
        val directory = Files.createTempDirectory("rustfmt")
        try {
            block(directory)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun formatsAsRustfmtDoes() {
        assumeRustfmt()
        assertEquals("fn main() {\n    let x = 1;\n}\n", RustFormat.format("fn  main( ){\nlet x=1;}", null, "    ").getOrThrow())
    }

    @Test
    fun tellsRustfmtTheEditionOfTheCrateTheFileIsIn() {
        assumeRustfmt()
        withDirectory { directory ->
            // A workspace whose member takes its edition from the workspace, as rust-analyzer reads it from Cargo.
            Files.writeString(directory.resolve("Cargo.toml"), "[workspace]\nmembers = [\"app\"]\nresolver = \"2\"\n[workspace.package]\nedition = \"2021\"\n")
            val app = Files.createDirectories(directory.resolve("app/src"))
            Files.writeString(directory.resolve("app/Cargo.toml"), "[package]\nname = \"app\"\nversion = \"0.1.0\"\nedition.workspace = true\n")
            Files.writeString(app.resolve("main.rs"), "fn main() {}\n")
            val file = app.resolve("main.rs")
            assertEquals("2021", RustFormat.edition(file.filePath))
            // async fn reads in 2021, not in rustfmt's own 2015, which a file outside any crate is formatted as.
            val text = "async  fn go( ) {}\n"
            assertEquals("async fn go() {}\n", RustFormat.format(text, file.filePath, "    ").getOrThrow())
            val loose = Files.createDirectories(directory.resolve("../${directory.fileName}-loose")).resolve("go.rs")
            try {
                assertEquals(null, RustFormat.edition(loose.filePath))
                val failure = RustFormat.format(text, loose.filePath, "    ").exceptionOrNull()
                assertTrue(failure != null && RustFormat.reason(failure).startsWith("rustfmt could not read it"), failure?.let(RustFormat::reason))
            } finally {
                loose.parent.toFile().deleteRecursively()
            }
            // A change to the manifest is read again.
            Files.writeString(directory.resolve("Cargo.toml"), "[workspace]\nmembers = [\"app\"]\nresolver = \"2\"\n[workspace.package]\nedition = \"2024\"\n")
            directory.resolve("Cargo.toml").toFile().setLastModified(System.currentTimeMillis() + 5_000)
            assertEquals("2024", RustFormat.edition(file.filePath))
        }
    }

    @Test
    fun readsTheRustfmtTomlBesideTheFile() {
        assumeRustfmt()
        withDirectory { directory ->
            Files.writeString(directory.resolve("rustfmt.toml"), "tab_spaces = 2\n")
            assertEquals("fn main() {\n  let x = 1;\n}\n", RustFormat.format("fn main() { let x = 1; }\n", directory.resolve("main.rs").filePath, "    ").getOrThrow())
        }
    }

    @Test
    fun leavesTextThatDoesNotParseAsItIs() {
        assumeRustfmt()
        val failure = RustFormat.format("fn main( {\n", null, "    ").exceptionOrNull()
        assertTrue(failure is RustFormat.Failure && RustFormat.reason(failure).startsWith("rustfmt could not read it"), failure?.let(RustFormat::reason))
    }
}
