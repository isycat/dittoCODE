package ditto.ide.module

import java.nio.file.Files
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

/** The file tree's file actions in a host's folder ([IdeFolder]): a new file or folder, a rename, a delete, the tabs following each. */
class IdeFolderTest {
    private val folder = Files.createTempDirectory("ditto-ide-files")
    private val host = FolderHost(folder)
    private val files = host.files

    @AfterTest
    fun cleanUp() {
        host.close()
        folder.toFile().deleteRecursively()
    }

    @Test
    fun aNewFileIsMadeAndOpensAndAPathMakesItsFolders() {
        val made = assertNotNull(files.create(folder, "Notes.md", directory = false))
        assertTrue(made.exists())
        assertEquals(made, host.front?.file, "it opens in front")
        val nested = assertNotNull(files.create(folder, "src/game/Main.kt", directory = false))
        assertEquals(folder.resolve("src/game/Main.kt"), nested)
        assertTrue(Files.isDirectory(folder.resolve("src/game")))
        assertNotNull(files.create(folder, "assets", directory = true))
        assertTrue(Files.isDirectory(folder.resolve("assets")))
    }

    @Test
    fun aCopyTakesTheNextFreeNameAndAFolderCopiesWithItsFiles() {
        val file = folder.resolve("Notes.md").also { it.writeText("# n\n") }
        val first = assertNotNull(files.copy(file, folder))
        val second = assertNotNull(files.copy(file, folder))
        assertEquals("Notes copy.md", first.fileName.toString())
        assertEquals("Notes copy 2.md", second.fileName.toString())
        assertEquals("# n\n", first.toFile().readText())
        val src = folder.resolve("src/game").also { Files.createDirectories(it) }
        src.resolve("Main.kt").writeText("val a = 1\n")
        val into = folder.resolve("other").also { Files.createDirectories(it) }
        val copied = assertNotNull(files.copy(folder.resolve("src"), into))
        assertEquals("val a = 1\n", copied.resolve("game/Main.kt").toFile().readText())
        assertEquals(null, files.copy(folder.resolve("src"), src), "a folder is not copied into itself")
    }

    @Test
    fun aNameTakenOrOutsideTheFolderIsRefusedAndSaid() {
        folder.resolve("Taken.kt").writeText("val a = 1\n")
        assertNull(files.create(folder, "Taken.kt", directory = false))
        assertEquals("Taken.kt is there already", host.said)
        assertNull(files.create(folder, "../outside.kt", directory = false))
        assertFalse(folder.parent.resolve("outside.kt").exists())
        assertEquals("val a = 1\n", folder.resolve("Taken.kt").readText(), "what was there stays")
    }

    @Test
    fun aRenameMovesTheFileAndItsTabFollowsInItsPlace() {
        val a = folder.resolve("A.kt").also { it.writeText("val a = 1\n") }
        val b = folder.resolve("B.kt").also { it.writeText("val b = 2\n") }
        host.open(a)
        host.open(b)
        val renamed = assertNotNull(files.rename(a, "First.kt"))
        assertFalse(a.exists())
        assertEquals("val a = 1\n", renamed.readText())
        assertEquals(listOf(renamed, b), host.tabs.map { it.file }, "the tab keeps its place")
        // A folder's files' tabs follow it too.
        val inside = folder.resolve("pkg").createDirectories().resolve("C.kt").also { it.writeText("val c = 3\n") }
        host.open(inside)
        val moved = assertNotNull(files.rename(folder.resolve("pkg"), "game"))
        assertEquals(moved.resolve("C.kt"), host.tabs.last().file)
    }

    @Test
    fun aFileWithUnsavedChangesIsNotRenamedUnderIt() {
        val a = folder.resolve("A.kt").also { it.writeText("val a = 1\n") }
        host.open(a)
        host.front!!.editor.selectOne(ditto.ide.code.Place(0, 0))
        ditto.ide.code.CodeActions.type(host.front!!.editor, "// ")
        assertNull(files.rename(a, "B.kt"))
        assertTrue(a.exists())
    }

    @Test
    fun aDeleteRemovesTheFolderAndClosesItsTabs() {
        val inside = folder.resolve("pkg").createDirectories().resolve("C.kt").also { it.writeText("val c = 3\n") }
        host.open(inside)
        files.delete(folder.resolve("pkg"))
        assertFalse(folder.resolve("pkg").exists())
        assertTrue(host.tabs.isEmpty())
    }
}
