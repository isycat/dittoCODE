package ditto.ide.module

import ditto.ide.Disk
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.onUi
import androidx.compose.ui.geometry.Offset
import java.awt.event.KeyEvent
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.systemFiles

/** The file tree as it is pressed and typed in. Its rows are 28 high and 1 apart. */
class FileTreeScreenTest {
    private val dir = runBlocking { systemFiles.temporaryDirectory("ditto-file-tree") }
    private val host by lazy { onUi { DirectoryHost(dir) } }
    private val deleting = mutableListOf<FilePath>()

    @AfterTest
    fun cleanUp() {
        onUi { host.close() }
        Disk.deleteTree(dir)
    }

    private fun write(name: String) = dir.resolve(name).also {
        Disk.createDirectories(it.parent!!)
        Disk.createFile(it)
    }

    private fun shown(test: CodeScene.() -> Unit) =
        CodeScene(CodeEditor("", Language.PLAIN), width = 400, height = 600, content = { FileTree(host.files) { deleting += it } }).use { scene ->
            scene.test()
        }

    private fun CodeScene.row(index: Int) = click(120f, index * 33f + 16f)

    private fun CodeScene.tap(key: Int, char: Char = KeyEvent.CHAR_UNDEFINED) {
        key(key, char = char)
        settle()
    }

    /** Draws until [count] rows show: they are read off the interface's thread, and on a slow disk come late. */
    private fun CodeScene.rowsShow(count: Int) = renderUntil("$count rows") {
        val picture = render().use { org.jetbrains.skia.Bitmap.makeFromImage(it) }
        fun drawn(row: Int): Boolean {
            val y = row * 33 + 16
            return (0 until 200).any { x -> picture.getColor(x, y) != picture.getColor(0, 590) }
        }
        try { drawn(count - 1) && !drawn(count) } finally { picture.close() }
    }

    /** Has what a press or a key began take its place, as a field given the keys. */
    private fun CodeScene.settle() = repeat(15) {
        Thread.sleep(10)
        frames(1)
    }

    private val front get() = onUi { host.front?.file?.name }

    @Test
    fun aPressOpensAndTheKeysWalkFoldAndKeep() {
        write("a/b.txt")
        write("a/c.txt")
        write("d.txt")
        shown {
            rowsShow(2)
            row(0)
            // a opens: b lies under it.
            rowsShow(4)
            row(1)
            assertEquals("b.txt", front)
            assertTrue(onUi { host.previews(host.front!!) }, "a press previews")
            frames(3)
            tap(KeyEvent.VK_DOWN)
            assertEquals("b.txt", front, "the arrows choose and open nothing")
            tap(KeyEvent.VK_ENTER, '\n')
            assertEquals("c.txt", front)
            assertFalse(onUi { host.previews(host.front!!) }, "Enter keeps")
            tap(KeyEvent.VK_DELETE, '\u007f')
            assertEquals(listOf("c.txt"), deleting.map { it.name })
            // To a, folded by Left, and past it to d.
            tap(KeyEvent.VK_LEFT)
            tap(KeyEvent.VK_LEFT)
            rowsShow(2)
            tap(KeyEvent.VK_DOWN)
            tap(KeyEvent.VK_ENTER, '\n')
            assertEquals("d.txt", front)
        }
    }

    @Test
    fun ctrlAndShiftChooseSeveralWhichDeleteTogether() {
        write("a.txt")
        write("b.txt")
        write("c.txt")
        write("d.txt")
        shown {
            rowsShow(4)
            row(0)
            settle()
            drag(Offset(120f, 2 * 33f + 16f), ctrl = true)
            settle()
            assertEquals("a.txt", front, "Ctrl chooses and opens nothing")
            tap(KeyEvent.VK_DELETE, '\u007f')
            assertEquals(listOf("a.txt", "c.txt"), deleting.map { it.name })
            deleting.clear()
            row(1)
            settle()
            drag(Offset(120f, 3 * 33f + 16f), shift = true)
            settle()
            tap(KeyEvent.VK_DELETE, '\u007f')
            assertEquals(listOf("b.txt", "c.txt", "d.txt"), deleting.map { it.name }.sorted())
        }
    }

    @Test
    fun f2RenamesInPlaceAndEscapeLeavesIt() {
        write("a.txt")
        write("b.txt")
        shown {
            rowsShow(2)
            row(0)
            settle()
            tap(KeyEvent.VK_F2)
            // Its name without the ending is chosen.
            type("notes")
            tap(KeyEvent.VK_ENTER, '\n')
            assertEquals(listOf("b.txt", "notes.txt"), Disk.list(dir).map { it.name }.sorted())
            renderUntil("the renamed row read") { row(0); front == "b.txt" }
            settle()
            tap(KeyEvent.VK_F2)
            type("other")
            tap(KeyEvent.VK_ESCAPE)
            assertTrue(Disk.exists(dir.resolve("b.txt")))
            // The keys are the tree's again.
            renderUntil("Delete heard by the tree") { tap(KeyEvent.VK_DELETE, '\u007f'); deleting.isNotEmpty() }
            assertEquals("b.txt", deleting.first().name)
        }
    }

    @Test
    fun renameAllowsCaseOnlyChangeAndStillRejectsExistingSibling() {
        val notes = write("notes.txt")
        write("other.txt")
        onUi { host.open(notes) }
        assertEquals("notes.txt", front)

        val renamed = onUi { host.files.rename(notes, "Notes.txt") }
        assertEquals(dir.resolve("Notes.txt"), renamed)
        assertEquals(listOf("Notes.txt", "other.txt"), Disk.list(dir).map { it.name }.sorted())
        assertEquals("Notes.txt", front)

        val blocked = onUi { host.files.rename(dir.resolve("Notes.txt"), "other.txt") }
        assertEquals(null, blocked)
        assertEquals(listOf("Notes.txt", "other.txt"), Disk.list(dir).map { it.name }.sorted())
    }

    @Test
    fun renamingExpandedDirectoryKeepsItExpandedAndSelected() {
        write("alpha/child.txt")
        write("zeta.txt")
        shown {
            rowsShow(2)
            row(0)
            // alpha opens: child.txt lies under it, followed by zeta.txt.
            rowsShow(3)
            tap(KeyEvent.VK_F2)
            type("beta")
            tap(KeyEvent.VK_ENTER, '\n')
            renderUntil("renamed directory stays expanded with child visible") {
                Disk.exists(dir.resolve("beta/child.txt")) && !Disk.exists(dir.resolve("alpha"))
            }
            rowsShow(3)
            // Delete acts on the still-selected renamed directory beta (not the stale alpha path).
            renderUntil("Delete targets renamed beta") { tap(KeyEvent.VK_DELETE, '\u007f'); deleting.isNotEmpty() }
            assertEquals("beta", deleting.first().name)
        }
    }
}
