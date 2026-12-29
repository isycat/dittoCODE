package ditto.ide.module

import ditto.ide.Disk
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The file tree's file actions in a host's directory ([IdeDirectory]): a new file or directory, a rename, a delete, the tabs following each. */
class IdeDirectoryTest {
    private val scratch = Scratch("ditto-ide-files")
    private val dir = scratch.dir
    private val host = DirectoryHost(dir)
    private val files = host.files

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.delete()
    }

    @Test
    fun aNewFileIsMadeAndOpensAndAPathMakesItsDirectories() {
        val made = assertNotNull(files.create(dir, "Notes.md", directory = false))
        assertTrue(Disk.exists(made))
        assertEquals(made, host.front?.file, "it opens in front")
        val nested = assertNotNull(files.create(dir, "src/game/Main.kt", directory = false))
        assertEquals(dir.resolve("src/game/Main.kt"), nested)
        assertTrue(Disk.isDirectory(dir.resolve("src/game")))
        assertNotNull(files.create(dir, "assets", directory = true))
        assertTrue(Disk.isDirectory(dir.resolve("assets")))
    }

    @Test
    fun aCopyTakesTheNextFreeNameAndADirectoryCopiesWithItsFiles() {
        val file = scratch.file("Notes.md", "# n\n")
        val first = assertNotNull(files.copy(file, dir))
        val second = assertNotNull(files.copy(file, dir))
        assertEquals("Notes copy.md", first.name)
        assertEquals("Notes copy 2.md", second.name)
        assertEquals("# n\n", Disk.text(first))
        val src = scratch.directory("src/game")
        scratch.file("src/game/Main.kt", "val a = 1\n")
        val into = scratch.directory("other")
        val copied = assertNotNull(files.copy(dir.resolve("src"), into))
        assertEquals("val a = 1\n", Disk.text(copied.resolve("game/Main.kt")))
        assertEquals(null, files.copy(dir.resolve("src"), src), "a directory is not copied into itself")
    }

    @Test
    fun aNameTakenOrOutsideTheDirectoryIsRefusedAndSaid() {
        scratch.file("Taken.kt", "val a = 1\n")
        assertNull(files.create(dir, "Taken.kt", directory = false))
        assertEquals("Taken.kt is there already", host.said)
        assertNull(files.create(dir, "../outside.kt", directory = false))
        assertFalse(Disk.exists(dir.parent!!.resolve("outside.kt")))
        assertEquals("val a = 1\n", Disk.text(dir.resolve("Taken.kt")), "what was there stays")
    }

    @Test
    fun aRenameMovesTheFileAndItsTabFollowsInItsPlace() {
        val a = scratch.file("A.kt", "val a = 1\n")
        val b = scratch.file("B.kt", "val b = 2\n")
        host.open(a)
        host.open(b)
        val renamed = assertNotNull(files.rename(a, "First.kt"))
        assertFalse(Disk.exists(a))
        assertEquals("val a = 1\n", Disk.text(renamed))
        assertEquals(listOf(renamed, b), host.tabs.map { it.file }, "the tab keeps its place")
        // A directory's files' tabs follow it too.
        val inside = scratch.file("pkg/C.kt", "val c = 3\n")
        host.open(inside)
        val moved = assertNotNull(files.rename(dir.resolve("pkg"), "game"))
        assertEquals(moved.resolve("C.kt"), host.tabs.last().file)
    }

    @Test
    fun aFileWithUnsavedChangesIsNotRenamedUnderIt() {
        val a = scratch.file("A.kt", "val a = 1\n")
        host.open(a)
        host.front!!.editor.selectOne(ditto.ide.code.Place(0, 0))
        ditto.ide.code.CodeActions.type(host.front!!.editor, "// ")
        assertNull(files.rename(a, "B.kt"))
        assertTrue(Disk.exists(a))
    }

    @Test
    fun aDeleteRemovesTheDirectoryAndClosesItsTabs() {
        val inside = scratch.file("pkg/C.kt", "val c = 3\n")
        host.open(inside)
        files.delete(dir.resolve("pkg"))
        assertFalse(Disk.exists(dir.resolve("pkg")))
        assertTrue(host.tabs.isEmpty())
    }
}
