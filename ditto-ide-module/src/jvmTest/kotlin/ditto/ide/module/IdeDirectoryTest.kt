package ditto.ide.module

import toolkit.files.filePath
import toolkit.files.path
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The file tree's file actions in a host's directory ([IdeDirectory]): a new file or directory, a rename, a delete, the tabs following each. */
class IdeDirectoryTest {
    private val dir = Files.createTempDirectory("ditto-ide-files")
    private val host = DirectoryHost(dir)
    private val files = host.files

    // The directory's actions on java.nio paths, as the test makes its files.
    private fun create(at: Path, name: String, directory: Boolean): Path? = files.create(at.filePath, name, directory)?.path
    private fun copy(from: Path, into: Path): Path? = files.copy(from.filePath, into.filePath)?.path
    private fun rename(path: Path, name: String): Path? = files.rename(path.filePath, name)?.path
    private fun delete(path: Path) = files.delete(path.filePath)

    @AfterTest
    fun cleanUp() {
        host.close()
        dir.toFile().deleteRecursively()
    }

    @Test
    fun aNewFileIsMadeAndOpensAndAPathMakesItsDirectories() {
        val made = assertNotNull(create(dir, "Notes.md", directory = false))
        assertTrue(made.exists())
        assertEquals(made.filePath, host.front?.file, "it opens in front")
        val nested = assertNotNull(create(dir, "src/game/Main.kt", directory = false))
        assertEquals(dir.resolve("src/game/Main.kt"), nested)
        assertTrue(Files.isDirectory(dir.resolve("src/game")))
        assertNotNull(create(dir, "assets", directory = true))
        assertTrue(Files.isDirectory(dir.resolve("assets")))
    }

    @Test
    fun aCopyTakesTheNextFreeNameAndADirectoryCopiesWithItsFiles() {
        val file = dir.resolve("Notes.md").also { it.writeText("# n\n") }
        val first = assertNotNull(copy(file, dir))
        val second = assertNotNull(copy(file, dir))
        assertEquals("Notes copy.md", first.fileName.toString())
        assertEquals("Notes copy 2.md", second.fileName.toString())
        assertEquals("# n\n", first.toFile().readText())
        val src = dir.resolve("src/game").also { Files.createDirectories(it) }
        src.resolve("Main.kt").writeText("val a = 1\n")
        val into = dir.resolve("other").also { Files.createDirectories(it) }
        val copied = assertNotNull(copy(dir.resolve("src"), into))
        assertEquals("val a = 1\n", copied.resolve("game/Main.kt").toFile().readText())
        assertEquals(null, copy(dir.resolve("src"), src), "a directory is not copied into itself")
    }

    @Test
    fun aNameTakenOrOutsideTheDirectoryIsRefusedAndSaid() {
        dir.resolve("Taken.kt").writeText("val a = 1\n")
        assertNull(create(dir, "Taken.kt", directory = false))
        assertEquals("Taken.kt is there already", host.said)
        assertNull(create(dir, "../outside.kt", directory = false))
        assertFalse(dir.parent.resolve("outside.kt").exists())
        assertEquals("val a = 1\n", dir.resolve("Taken.kt").readText(), "what was there stays")
    }

    @Test
    fun aRenameMovesTheFileAndItsTabFollowsInItsPlace() {
        val a = dir.resolve("A.kt").also { it.writeText("val a = 1\n") }
        val b = dir.resolve("B.kt").also { it.writeText("val b = 2\n") }
        host.open(a)
        host.open(b)
        val renamed = assertNotNull(rename(a, "First.kt"))
        assertFalse(a.exists())
        assertEquals("val a = 1\n", renamed.readText())
        assertEquals(listOf(renamed, b).map { it.filePath }, host.tabs.map { it.file }, "the tab keeps its place")
        // A directory's files' tabs follow it too.
        val inside = dir.resolve("pkg").createDirectories().resolve("C.kt").also { it.writeText("val c = 3\n") }
        host.open(inside)
        val moved = assertNotNull(rename(dir.resolve("pkg"), "game"))
        assertEquals(moved.resolve("C.kt").filePath, host.tabs.last().file)
    }

    @Test
    fun aFileWithUnsavedChangesIsNotRenamedUnderIt() {
        val a = dir.resolve("A.kt").also { it.writeText("val a = 1\n") }
        host.open(a)
        host.front!!.editor.selectOne(ditto.ide.code.Place(0, 0))
        ditto.ide.code.CodeActions.type(host.front!!.editor, "// ")
        assertNull(rename(a, "B.kt"))
        assertTrue(a.exists())
    }

    @Test
    fun aDeleteRemovesTheDirectoryAndClosesItsTabs() {
        val inside = dir.resolve("pkg").createDirectories().resolve("C.kt").also { it.writeText("val c = 3\n") }
        host.open(inside)
        delete(dir.resolve("pkg"))
        assertFalse(dir.resolve("pkg").exists())
        assertTrue(host.tabs.isEmpty())
    }
}
