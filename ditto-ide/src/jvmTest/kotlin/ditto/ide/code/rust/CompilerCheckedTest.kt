package ditto.ide.code.rust

import toolkit.files.filePath
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Which files the compiler compiled clean, by Cargo's own freshness rule: a crate that compiles clean is clean; once one
 * of its files has an error, none of its files is, so no error in a crate that does not compile is ever called false.
 */
class CompilerCheckedTest {
    @Test
    fun aCrateIsCleanOnlyWhileItCompiles() {
        val cargo = ditto.ide.code.Programs.tool("cargo")
        Assumptions.assumeTrue(runCatching { ProcessBuilder(cargo, "--version").start().waitFor() == 0 }.getOrDefault(false), "cargo")
        val dir = Files.createTempDirectory("rust-compiled")
        try {
            Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"compiled\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n[dependencies]\n")
            Files.createDirectories(dir.resolve("src"))
            val lib = dir.resolve("src/lib.rs")
            val other = dir.resolve("src/other.rs")
            Files.writeString(lib, "mod other;\npub fn one() -> u32 { other::two() - 1 }\n")
            Files.writeString(other, "pub fn two() -> u32 { 2 }\n")
            fun check(): Int {
                val process = ProcessBuilder(cargo, "check", "--quiet").directory(dir.toFile()).redirectErrorStream(true).apply { environment()["RUSTUP_AUTO_INSTALL"] = "0" }.start()
                process.inputStream.readAllBytes()
                assertTrue(process.waitFor(120, TimeUnit.SECONDS))
                return process.exitValue()
            }
            val compiled = CompilerChecked(dir.filePath)

            assertEquals(0, check())
            compiled.read()
            assertTrue(compiled.clean(lib.filePath), "lib.rs compiled clean")
            assertTrue(compiled.clean(other.filePath), "other.rs compiled clean")

            // An error in one file: the crate does not compile, so neither file is clean, the one without the error too.
            Files.writeString(other, "pub fn two() -> u32 { \"two\" }\n")
            assertEquals(101, check())
            compiled.read()
            assertFalse(compiled.clean(other.filePath), "other.rs has an error")
            assertFalse(compiled.clean(lib.filePath), "lib.rs is in a crate that does not compile")
            assertTrue(compiled.reached(other.filePath), "the compiler read other.rs: its errors are its own")

            // Fixed: clean again.
            Files.writeString(other, "pub fn two() -> u32 { 2 }\n")
            assertEquals(0, check())
            compiled.read()
            assertTrue(compiled.clean(lib.filePath))
            assertTrue(compiled.clean(other.filePath))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun aCrateACheckNeverReachesIsNotReached() {
        val cargo = ditto.ide.code.Programs.tool("cargo")
        Assumptions.assumeTrue(runCatching { ProcessBuilder(cargo, "--version").start().waitFor() == 0 }.getOrDefault(false), "cargo")
        val dir = Files.createTempDirectory("rust-unreached")
        try {
            // A dependency whose build script refuses this machine, as a crate for another system's does: the check stops
            // there, and the crate using it is never compiled.
            Files.writeString(dir.resolve("Cargo.toml"), "[workspace]\nmembers = [\"dep\", \"app\"]\nresolver = \"2\"\n")
            for (name in listOf("dep", "app")) Files.createDirectories(dir.resolve("$name/src"))
            Files.writeString(dir.resolve("dep/Cargo.toml"), "[package]\nname = \"dep\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
            Files.writeString(dir.resolve("dep/build.rs"), "fn main() { panic!(\"dep builds only for another system\"); }\n")
            Files.writeString(dir.resolve("dep/src/lib.rs"), "pub fn two() -> u32 { 2 }\n")
            Files.writeString(dir.resolve("app/Cargo.toml"), "[package]\nname = \"app\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n[dependencies]\ndep = { path = \"../dep\" }\n")
            val app = dir.resolve("app/src/lib.rs")
            Files.writeString(app, "pub fn one() -> u32 { dep::two() - 1 }\n")
            val process = ProcessBuilder(cargo, "check", "--quiet", "--workspace").directory(dir.toFile()).redirectErrorStream(true).apply { environment()["RUSTUP_AUTO_INSTALL"] = "0" }.start()
            process.inputStream.readAllBytes()
            assertTrue(process.waitFor(120, TimeUnit.SECONDS))
            assertEquals(101, process.exitValue())
            val compiled = CompilerChecked(dir.filePath)
            compiled.read()
            assertFalse(compiled.reached(app.filePath), "app was never compiled")
            assertFalse(compiled.clean(app.filePath))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun depInfoRules() {
        val rules = CompilerChecked.rules("/t/libx-1.rmeta: src/lib.rs src/a\\ b.rs\n\nsrc/lib.rs:\nC:\\t\\x.rmeta: C:\\s\\lib.rs\n")
        assertEquals(listOf("src/lib.rs", "src/a b.rs"), rules.first { it.first == "/t/libx-1.rmeta" }.second)
        assertEquals(listOf("C:\\s\\lib.rs"), rules.first { it.first == "C:\\t\\x.rmeta" }.second)
        assertEquals(emptyList(), rules.first { it.first == "src/lib.rs" }.second)
    }
}
