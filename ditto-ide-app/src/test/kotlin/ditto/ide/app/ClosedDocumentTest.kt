package ditto.ide.app

import ditto.ide.code.COMMAND_MASK
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.Place
import toolkit.ui.EditorTheme
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.lang.ref.WeakReference
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteRecursively
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A document whose tab was closed leaves memory, whatever its view was, while the window goes on with another. */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class ClosedDocumentTest {
    private val directory = Files.createTempDirectory("ditto-ide-closed")

    @AfterTest
    fun cleanUp() = directory.deleteRecursively()

    /** Opens [file], has it drawn and pointed at, and closes it: nothing here holds it any more. */
    private fun openedAndClosed(workspace: IdeTestWindow, scene: CodeScene, file: Path): WeakReference<Any> {
        workspace.open(file)
        val document = assertNotNull(workspace.front, "$file opens")
        assertEquals(file.fileName.toString(), document.name)
        scene.frames(10)
        scene.click(900f, 400f)
        scene.frames(10)
        scene.key(KeyEvent.VK_F, COMMAND_MASK)
        scene.frames(10)
        scene.key(KeyEvent.VK_ESCAPE)
        scene.frames(5)
        if (document.name == "settings.yaml") {
            // A list of suggestions stands over it as it closes.
            document.editor.selectOne(Place(1, 4))
            scene.key(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK, ' ')
            scene.renderUntil("the anchor offered") { document.commands.offered() == listOf("first") }
            scene.frames(10)
        }
        workspace.documents.close(workspace.code.tabOf(document))
        scene.frames(10)
        return WeakReference(document)
    }

    @Test
    fun aClosedDocumentLeavesMemory() {
        val files = FILES.map { (name, text) -> directory.resolve(name).also { it.writeText(text) } }
        val workspace = IdeTestWindow(directory)
        // In the theme the program has round its window: what that keeps outlives a document.
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { EditorTheme { workspace.Content() } }).use { scene ->
            workspace.open(directory.resolve("stays.txt").also { it.writeText("stays open") })
            scene.frames(10)
            val closed = files.map { it.fileName.toString() to openedAndClosed(workspace, scene, it) }
            assertEquals(listOf("stays.txt"), workspace.tabs.map { it.name })
            var held = closed
            // What was read ahead of a view may end a moment after it.
            for (turn in 1..100) {
                scene.frames(1)
                System.gc()
                held = held.filter { it.second.get() != null }
                if (held.isEmpty()) break
                Thread.sleep(50)
            }
            assertEquals(emptyList(), held.map { it.first }, "closed and still in memory")
        }
        workspace.close()
    }

    private companion object {
        val FILES = listOf(
            "page.md" to "# Page\n\nSome **bold** text and `code`.\n\n| a | b |\n|---|---|\n| 1 | 2 |\n",
            "table.csv" to "name,moons\nEarth,1\nMars,2\n",
            "data.json" to "{ \"a\": [1, 2, 3] }\n",
            "settings.yaml" to "a: &first 1\nb: *\n",
            "notes.txt" to "Some notes.\n",
            "drawing.svg" to "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><rect width=\"5\" height=\"5\"/></svg>\n",
        )
    }
}
