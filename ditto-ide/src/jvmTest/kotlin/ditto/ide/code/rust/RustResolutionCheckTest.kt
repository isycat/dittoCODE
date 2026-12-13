package ditto.ide.code.rust

import toolkit.files.filePath
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Rust resolution check on Cargo packages made for the test. Left out where there is no rust-analyzer to run. */
class RustResolutionCheckTest {
    // The rust-analyzer the build ships (the test task names it), else the toolchain's.
    private fun assumeRustAnalyzer() = Assumptions.assumeTrue(RustAnalyzer.command(Path.of(".").filePath) != null, "a rust-analyzer to run")

    /** One clean file, one with a type error; the check writes no Cargo.lock into the package. */
    @Test
    fun countsTheEditorsErrorsBesideTheCompilers() {
        assumeRustAnalyzer()
        val dir = Files.createTempDirectory("rust-resolution")
        try {
            Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"fixture\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n[dependencies]\n")
            Files.createDirectories(dir.resolve("src"))
            Files.writeString(dir.resolve("src/main.rs"), "mod other;\n\nfn main() {\n    other::one();\n    let wrong: i32 = \"text\";\n}\n")
            Files.writeString(dir.resolve("src/other.rs"), "pub fn one() -> i32 {\n    1\n}\n")
            val text = ByteArrayOutputStream()
            val out = PrintStream(text, true, Charsets.UTF_8)
            val result = RustResolutionCheck.check(dir, out)
            RustResolutionCheck.report(dir, result, out)
            val said = text.toString(Charsets.UTF_8)
            assertEquals(emptyMap(), result.failures, said)
            assertEquals(2, result.files.size, said)
            assertEquals(1, result.compiler, said)
            assertTrue(result.saved >= 1, said)
            assertEquals(0, result.files.first { it.file.fileName.toString() == "other.rs" }.saved.size, said)
            assertTrue(Files.notExists(dir.resolve("Cargo.lock")), said)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    /** The compiler's error in a path dependency outside the checked directory: in no counted file, yet in the totals and said. */
    @Test
    fun countsTheCompilersErrorsOutsideTheDirectory() {
        assumeRustAnalyzer()
        val parent = Files.createTempDirectory("rust-resolution")
        try {
            val dir = Files.createDirectories(parent.resolve("fixture/src"))
            Files.writeString(dir.resolveSibling("Cargo.toml"), "[package]\nname = \"fixture\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n[dependencies]\nhelper = { path = \"../helper\" }\n")
            Files.writeString(dir.resolve("main.rs"), "fn main() {\n    helper::two();\n}\n")
            Files.createDirectories(parent.resolve("helper/src"))
            Files.writeString(parent.resolve("helper/Cargo.toml"), "[package]\nname = \"helper\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
            Files.writeString(parent.resolve("helper/src/lib.rs"), "pub fn two() -> i32 {\n    \"two\"\n}\n")
            val text = ByteArrayOutputStream()
            val out = PrintStream(text, true, Charsets.UTF_8)
            val root = parent.resolve("fixture")
            val result = RustResolutionCheck.check(root, out)
            RustResolutionCheck.report(root, result, out)
            val said = text.toString(Charsets.UTF_8)
            assertEquals(1, result.files.size, said)
            assertEquals(1, result.elsewhere.size, said)
            assertEquals(1, result.compiler, said)
            assertTrue(said.lines().any { "helper" in it && "compiler 2" in it }, said)
            assertTrue(said.lines().last { it.isNotBlank() }.endsWith("the compiler's 1"), said)
        } finally {
            parent.toFile().deleteRecursively()
        }
    }
}
