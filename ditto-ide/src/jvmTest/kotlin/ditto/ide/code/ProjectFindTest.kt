package ditto.ide.code

import kotlinx.coroutines.runBlocking
import toolkit.files.filePath
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Find in Files reads a project's own files in path order, its unsaved texts where open, a mask's files alone. */
class ProjectFindTest {
    private val directory = Files.createTempDirectory("ditto-project-find")
    private val root = directory.filePath

    private fun write(name: String, text: String) {
        val file = directory.resolve(name)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    @AfterTest
    fun cleanUp() {
        directory.toFile().deleteRecursively()
    }

    @Test
    fun filesComeInPathOrderLeavingOutWhatToolsKeep() = runBlocking {
        for (name in listOf("b.kt", "a/z.kt", "a.kt", "a-b/c.kt", "build/out.kt", ".git/HEAD", "src/build/kept.kt")) write(name, "x")
        Files.write(directory.resolve("big.bin"), ByteArray((ProjectFind.MAX_BYTES + 1).toInt()))
        assertEquals(listOf("a-b/c.kt", "a.kt", "a/z.kt", "b.kt"), ProjectFind.files(root).map { it.relativeTo(root) })
    }

    @Test
    fun noDirectoryHasNoFiles() = runBlocking {
        assertEquals(emptyList(), ProjectFind.files(root.resolve("missing")))
    }

    @Test
    fun aSearchReadsOpenFilesAsTheyStandAndOnlyMaskedOnes() = runBlocking {
        write("A.kt", "val one = 1\n")
        write("B.kt", "val two = one\n")
        write("BTest.kt", "val test = one\n")
        write("C.txt", "one\n")
        val found = ProjectFind.search(root, FindQuery("one"), "*.kt, !*Test.kt", mapOf(root.resolve("A.kt") to "\n\nval uno = one\n")) { it.decodeToString() }
        assertEquals(listOf("A.kt 2:10", "B.kt 0:10"), found.hits.map { "${it.file.name} ${it.line}:${it.column}" })
        assertEquals(2, found.files)
    }

    @Test
    fun searchRespectsLimitAcrossFilesAndWithinOneLargeFile() = runBlocking {
        write("Many.txt", "x ".repeat(ProjectFind.LIMIT + 500))
        write("Next.txt", "x\n")
        val found = ProjectFind.search(root, FindQuery("x"), "", emptyMap()) { it.decodeToString() }
        assertEquals(ProjectFind.LIMIT, found.hits.size)
        assertEquals(1, found.files)
        kotlin.test.assertTrue(found.more)
    }

    @Test
    fun skipsCargoTargetButKeepsOrdinaryTargetDirAndPrefiltersDecode() = runBlocking {
        write("crate/Cargo.toml", "[package]\nname = \"demo\"\n")
        write("crate/src/lib.rs", "fn findMe() {}\n")
        write("crate/target/debug/lib.rs", "fn findMe() {}\n")
        write("plain/target/keep.kt", "fun findMe() {}\n")
        write("plain/other.kt", "fun unrelated() {}\n")
        var decoded = 0
        val found = ProjectFind.search(root, FindQuery("findMe"), "", emptyMap()) { bytes ->
            decoded++
            bytes.decodeToString()
        }
        assertEquals(listOf("crate/src/lib.rs", "plain/target/keep.kt"), found.hits.map { it.file.relativeTo(root) })
        assertEquals(2, decoded, "ASCII byte pre-filter should skip decoding non-matching files")
    }
}
