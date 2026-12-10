package ditto.ide.code

import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Folding never fails on text as it is typed: every prefix of the corpus's YAML, Markdown and Slang (each a file cut
 * short mid-token, mid-line, mid-block), and every YAML file the repository holds, folds without an error, its regions
 * within the text and each ending after it starts.
 */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class FoldingWhileTypingTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance")

    private fun check(name: String, text: String) {
        val provider = Language.forFile(name).folding ?: error("$name has no folding")
        val regions = try {
            provider.regions(text)
        } catch (failure: Throwable) {
            throw AssertionError("$name failed to fold at ${text.length} characters: ${text.takeLast(40)}", failure)
        }
        assertTrue(regions.all { it.start in 0..text.length && it.end in it.start..text.length }, "$name's regions lie within its ${text.length} characters")
    }

    @Test
    fun everyPrefixOfTheCorpusFolds() {
        for (name in listOf("FoldingEdges.yaml", "FoldingEdges2.yaml", "FoldingEdges.md", "FoldingFront.md")) {
            val text = corpus.resolve(name).readText().replace("\r\n", "\n")
            for (length in 0..text.length) check(name, text.substring(0, length))
        }
        val slang = corpus.resolve("foliage_material.slang").readText().replace("\r\n", "\n")
        for (length in 0..slang.length step 7) check("x.slang", slang.substring(0, length))
    }

    @Test
    fun everyYamlFileOfTheRepositoryFolds() {
        val root = Path.of(System.getProperty("user.dir")).parent
        // The repository's own files, as git lists them (tracked, and new ones it does not ignore): never what builds
        // write, which other tests of the same build make and delete while this one reads.
        val git = ProcessBuilder("git", "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", "*.yaml", "*.yml")
            .directory(root.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val listed = git.inputStream.bufferedReader().readText()
        assertEquals(0, git.waitFor(), "git lists the repository's files")
        val files = listed.split('\u0000').filter { it.isNotEmpty() }.distinct().map(root::resolve).filter { it.isRegularFile() }
        assertTrue(files.isNotEmpty())
        for (file in files) check(file.fileName.toString(), file.readText().replace("\r\n", "\n"))
    }
}
