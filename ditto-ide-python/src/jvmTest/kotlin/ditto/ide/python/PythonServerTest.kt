package ditto.ide.python

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the machine's Python language server says of a document's blocks; skipped where it has none. */
class PythonServerTest {
    @Test
    fun blocksAreCompletedAndChecked() = runBlocking {
        val dir = Files.createTempDirectory("ditto-python-server")
        System.getProperty("ditto.ide.python.venv")?.let { Files.createSymbolicLink(dir.resolve(".venv"), Path.of(it)) }
        dir.resolve("trips.py").writeText("def longest(walks):\n    return max(walks)\n")
        val command = PythonServer(null).command(dir.filePath)
        Assumptions.assumeTrue(command != null, "a Python language server")
        // The others see no name that is missing, or only with a package more.
        val checksNames = listOf("pyright", "ty").any { it in Path.of(command!!.first()).fileName.toString() }
        val blocks = PythonBlocks(dir.filePath)
        try {
            withTimeout(60_000) {
                suspend fun offers(text: String): List<String> {
                    var start = text.length
                    while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '_')) start--
                    return blocks.offers(text, start, text.length).map { it.text.substringBefore('(') }
                }
                offers("walks = [4.2, 11.8]\nwalks.app").let { assertTrue("append" in it, "$it\n${blocks.notes()}") }
                assertTrue("longest" in offers("import trips\nwalks = [4.2]\ntrips.lon"), "the files beside the document are there to import")
                assertTrue("markdown" in offers("markd"))
                assertEquals(emptyList(), blocks.diagnostics("walks = [4.2, 11.8]\nwalks\nmarkdown('**hi**')\ndef f(): pass\ndef f(): pass\nmax(walks)\n").map { it.message })
                // Right as it runs, wrong by its types: ty alone always says so.
                if ("ty" != Path.of(command!!.first()).fileName.toString().substringBefore('.')) {
                    assertEquals(emptyList(), blocks.diagnostics("by = {'a': 1}\nmax(by, key=by.get)\n").map { it.message })
                }
                if (checksNames) {
                    val wrong = blocks.diagnostics("walks = [4.2]\nprint(walk)\n").single { it.error }
                    assertEquals(1, wrong.start.line)
                    assertEquals(6, wrong.start.column)
                    assertTrue("walk" in wrong.message!!, wrong.message)
                }
                assertEquals(emptyList(), blocks.diagnostics("walks = [4.2]\nprint(walks)\n").map { it.message })
            }
        } finally {
            blocks.close()
            // The link goes first: deleting the directory would follow it into the environment.
            Files.deleteIfExists(dir.resolve(".venv"))
            dir.toFile().deleteRecursively()
        }
    }
}
