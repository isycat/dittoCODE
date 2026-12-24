package ditto.ide.module

import ditto.ide.Disk
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.onUi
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
            scene.frames(5)
            scene.test()
        }

    private fun CodeScene.row(index: Int) = click(120f, index * 29f + 14f)

    private fun CodeScene.tap(key: Int, char: Char = KeyEvent.CHAR_UNDEFINED) {
        key(key, char = char)
        settle()
    }

    /** Has what a press or a key began take its place: rows read off the interface's thread, a field given the keys. */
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
            row(0)
            // a opens: b lies under it.
            renderUntil("b opened by a press on its row") { row(1); front == "b.txt" }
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
            tap(KeyEvent.VK_DOWN)
            tap(KeyEvent.VK_ENTER, '\n')
            assertEquals("d.txt", front)
        }
    }

    @Test
    fun f2RenamesInPlaceAndEscapeLeavesIt() {
        write("a.txt")
        write("b.txt")
        shown {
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
            tap(KeyEvent.VK_DELETE, '\u007f')
            assertEquals(listOf("b.txt"), deleting.map { it.name })
        }
    }
}
