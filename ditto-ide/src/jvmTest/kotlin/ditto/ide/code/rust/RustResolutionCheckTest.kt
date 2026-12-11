package ditto.ide.code.rust

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Rust resolution check on a Cargo package made for the test: one clean file, one with a type error. Left out where the toolchain has no rust-analyzer. */
class RustResolutionCheckTest {
    @Test
    fun countsTheEditorsErrorsBesideTheCompilers() {
        val version = runCatching { ProcessBuilder(RustFormat.tool("rust-analyzer"), "--version").apply { environment()["RUSTUP_AUTO_INSTALL"] = "0" }.start().let { it.waitFor(); it.exitValue() } }.getOrDefault(-1)
        Assumptions.assumeTrue(version == 0, "the toolchain has rust-analyzer")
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
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
