package ditto.ide.code.rust

import ditto.ide.Disk
import ditto.ide.code.Programs
import kotlinx.coroutines.runBlocking
import toolkit.files.systemFiles
import kotlin.test.Test
import kotlin.test.assertEquals

/** Rust folded and formatted with no JVM in between, on the JVM and natively alike. */
class RustCodeTest {
    @Test
    fun rustFoldsWithRustAnalyzersParser() {
        val text = "fn f() {\n    g();\n}\n"
        assertEquals(listOf(text.indexOf('\n') to text.length - 1), rustFolding!!.regions(text).map { it.start to it.end })
    }

    @Test
    fun rustFormatsWithTheEditionOfItsCrate() {
        if (Programs.run(listOf(Programs.tool("rustfmt"), "--version"), null)?.exit != 0) return println("skipped: needs rustfmt")
        val dir = runBlocking { systemFiles.temporaryDirectory("rust-code") }
        try {
            Disk.createDirectories(dir.resolve("src"))
            Disk.write(dir.resolve("Cargo.toml"), "[package]\nname = \"app\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
            val file = dir.resolve("src/main.rs")
            Disk.write(file, "fn main() {}\n")
            assertEquals("2021", RustFormat.edition(file))
            // async fn reads in 2021, not in rustfmt's own 2015.
            assertEquals("async fn go() {}\n", RustFormat.format("async  fn go( ) {}\n", file, "    ").getOrThrow())
            assertEquals("rustfmt could not read it", RustFormat.reason(RustFormat.format("fn main( {\n", file, "    ").exceptionOrNull()!!).substringBefore(" ("))
        } finally {
            Disk.deleteTree(dir)
        }
    }
}
