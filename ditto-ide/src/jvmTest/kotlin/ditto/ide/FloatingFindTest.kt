package ditto.ide

import androidx.compose.ui.geometry.Offset
import ditto.ide.code.CodeScene
import ditto.ide.code.FindQuery
import ditto.ide.code.Place
import ditto.ide.code.onUi
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The panels that find in a file, in files and what uses a name: each floats at the right of the code and moves none of it. */
class FloatingFindTest {
    private val directory: Path = Files.createTempDirectory("ditto-floating-find")
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
    })

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private fun scene(document: CodeDocument, density: Float = 1f) =
        CodeScene(document.editor, width = (900 * density).toInt(), height = (700 * density).toInt(), density = density) { CodeDocumentPanel(documents, document) }

    private fun open(name: String, text: String): CodeDocument {
        Files.writeString(directory.resolve(name), text)
        return assertNotNull(documents.openFile(directory.resolve(name).filePath))
    }

    private fun CodeScene.settled(): Image {
        repeat(30) { render().close() }
        return render()
    }

    /** The colours of [image] in the columns before [right]. */
    private fun left(image: Image, right: Int): IntArray {
        val bitmap = Bitmap.makeFromImage(image)
        // Under the caret's line, which shows whether the code has the keyboard, and over the status line.
        return IntArray(right * (image.height - 80)) { bitmap.getColor(it % right, 40 + it / right) }
    }

    private val code = (1..60).joinToString("\n") { "val name$it = other(name${it - 1}, \"a value\") // $it" }

    @Test
    fun findFloatsOverTheCodeWithoutMovingItAndItsKeysHold() {
        val document = open("Main.txt", code)
        scene(document).use { scene ->
            val before = scene.settled()
            scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
            val after = scene.settled()
            // All but the panel: its width, its margin and its shadow.
            assertTrue(left(before, 480).contentEquals(left(after, 480)), "the code beside the panel is as it was")
            assertTrue(!left(before, 900).contentEquals(left(after, 900)), "the panel shows")
            for (c in "OTHER") {
                scene.type(c.toString())
                scene.render().close()
            }
            scene.renderUntil("found") { document.editor.selected(document.editor.primary) == "other" }
            scene.key(KeyEvent.VK_ENTER)
            assertEquals(1, onUi { document.editor.primary.start.line })
            scene.key(KeyEvent.VK_C, InputEvent.ALT_DOWN_MASK)
            scene.settled().close()
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("find-none.png")) }
            // The first Escape empties the field, the next closes.
            scene.key(KeyEvent.VK_ESCAPE)
            scene.settled().close()
            assertTrue(onUi { document.commands.findShown() }, "still open")
            scene.key(KeyEvent.VK_ESCAPE)
            assertTrue(left(before, 100).contentEquals(left(scene.settled(), 100)))
            assertTrue(onUi { !document.commands.findShown() }, "closed")
            // Escape gave the code the keyboard back: with a word selected, the panel opens on it, selected to type over.
            onUi { document.editor.selectOne(Place(0, 4), Place(0, 9)) }
            scene.key(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK)
            scene.settled().close()
            scene.type("value")
            scene.renderUntil("typed over") { document.editor.selected(document.editor.primary) == "value" }
            // Pressed again in the panel, all of it is selected again.
            scene.key(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK)
            scene.settled().close()
            scene.type("name1")
            scene.renderUntil("typed over again") { document.editor.selected(document.editor.primary) == "name1" }
            // The cross empties the field, which keeps the keyboard.
            scene.settled().close()
            scene.click(864f, 60f)
            scene.settled().close()
            scene.type("other")
            scene.renderUntil("typed after the cross") { document.editor.selected(document.editor.primary) == "other" }
        }
    }

    @Test
    fun oneClickPressesAButtonWhileAFieldHasTheKeyboard() {
        val document = open("Main.txt", code)
        scene(document).use { scene ->
            fun press(x: Float, y: Float) {
                // The search field has the keyboard before each.
                scene.click(660f, 60f, held = 3)
                scene.settled().close()
                scene.click(x, y, held = 3)
                scene.settled().close()
            }
            fun selected() = onUi { document.editor.primary }
            fun text() = onUi { document.editor.text }
            scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
            scene.settled().close()
            scene.type("value")
            scene.settled().close()
            val first = selected()
            press(864f, 94f)
            val second = selected()
            assertTrue(first != second, "next")
            press(834f, 94f)
            assertEquals(first, selected(), "previous")
            press(738f, 172f)
            assertEquals(59, text().split("value").size - 1, "replace")
            press(831f, 172f)
            assertEquals(0, text().split("value").size - 1, "replace all")
            press(838f, 28f)
            assertTrue(onUi { !document.commands.findShown() }, "close")
        }
    }

    @Test
    fun tabGoesToTheReplacementAndBackAndEscapeTakesBackWhatWasTypedThere() {
        val document = open("Main.txt", code)
        scene(document).use { scene ->
            scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
            scene.settled().close()
            scene.type("value")
            scene.settled().close()
            scene.key(KeyEvent.VK_TAB)
            scene.settled().close()
            scene.type("worth")
            scene.settled().close()
            scene.key(KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK)
            scene.settled().close()
            scene.type("other")
            scene.renderUntil("back in the search") { document.editor.selected(document.editor.primary) == "other" }
            scene.key(KeyEvent.VK_TAB)
            scene.settled().close()
            scene.key(KeyEvent.VK_A, InputEvent.ALT_DOWN_MASK)
            scene.renderUntil("replaced with what was typed there") { "worth" in document.editor.text && "other" !in document.editor.text }
            // Something typed in the replacement: Escape puts back what was there, and the panel stays.
            scene.key(KeyEvent.VK_TAB)
            scene.settled().close()
            scene.type("more")
            scene.settled().close()
            scene.key(KeyEvent.VK_ESCAPE)
            scene.settled().close()
            assertTrue(onUi { document.commands.findShown() }, "still open")
            scene.key(KeyEvent.VK_A, InputEvent.ALT_DOWN_MASK)
            scene.key(KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK)
            scene.settled().close()
            scene.type("worth")
            scene.settled().close()
            scene.key(KeyEvent.VK_A, InputEvent.ALT_DOWN_MASK)
            scene.renderUntil("replaced by what was kept") { "worth" in document.editor.text && "more" !in document.editor.text }
            // Something typed: Escape takes it back and the panel stays; then it leaves the field, then closes.
            scene.type("x")
            scene.settled().close()
            scene.key(KeyEvent.VK_ESCAPE)
            scene.settled().close()
            assertTrue(onUi { document.commands.findShown() }, "still open")
            scene.key(KeyEvent.VK_ESCAPE)
            scene.settled().close()
            assertTrue(onUi { !document.commands.findShown() }, "closed")
        }
    }

    @Test
    fun itsHeadingMovesItAndFoldsItAndFindUnfoldsIt() {
        val document = open("Main.txt", code)
        scene(document).use { scene ->
            scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
            val atFirst = scene.settled()
            val caret = onUi { document.editor.primary }
            // Carried by its heading to the left, where it floats over the code.
            scene.drag(Offset(650f, 28f), listOf(Offset(500f, 150f), Offset(300f, 300f)))
            val moved = scene.settled()
            CodeScene.captures?.let { scene.save(moved, it.resolve("find-moved.png")) }
            assertTrue(!left(atFirst, 480).contentEquals(left(moved, 480)), "it lies over the left now")
            assertEquals(caret, onUi { document.editor.primary }, "the code did not hear the drag")
            // A press on the heading folds it, and Ctrl+F unfolds it, the keyboard in the search.
            scene.click(200f, 300f)
            CodeScene.captures?.let { scene.save(scene.settled(), it.resolve("find-folded.png")) }
            scene.settled().close()
            // Its fields went with the fold: a press in the code gives that the keyboard, whose Ctrl+F opens the panel.
            scene.click(100f, 600f)
            scene.settled().close()
            scene.key(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK)
            scene.settled().close()
            scene.type("other")
            scene.renderUntil("typed") { document.editor.selected(document.editor.primary) == "other" }
        }
        // The panels keep their places while the program runs: put back for the tests after this one.
        onUi { ACTION_PLACES.putBack() }
    }

    @Test
    fun aPressOnThePanelIsNotTheCodes() {
        val document = open("Main.txt", code)
        scene(document).use { scene ->
            scene.key(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK)
            scene.settled().close()
            val caret = onUi { document.editor.primary }
            scene.click(620f, 82f)
            scene.settled().close()
            assertEquals(caret, onUi { document.editor.primary })
        }
    }

    @Test
    fun theyShowAsDesigned() {
        val captures = CodeScene.captures ?: return
        val kotlin = "package a\n\nclass Tree(val name: String) {\n    fun grow(by: Int) = by + 1\n}\n\nfun plant(tree: Tree): Tree {\n    val taller = tree.grow(by = 3)\n    return Tree(tree.name)\n}\n"
        Files.writeString(directory.resolve("Forest.kt"), "package a\n\nval oak = Tree(\"oak\")\nval ash = Tree(\"ash\")\n")
        val document = open("Tree.kt", kotlin.repeat(4))
        scene(document, 2f).use { scene ->
            onUi { document.editor.selectOne(Place(2, 6), Place(2, 10)) }
            scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
            scene.save(scene.settled(), captures.resolve("find.png"))
            scene.key(KeyEvent.VK_ESCAPE)
            onUi { documents.projectFind.open("Tree") }
            scene.renderUntil("found") { documents.projectFind.result.hits.isNotEmpty() }
            onUi { documents.projectFind.query = FindQuery("Tree", matchCase = true) }
            scene.settled().close()
            Thread.sleep(500)
            onUi { documents.projectFind.chosen = 2 }
            scene.save(scene.settled(), captures.resolve("find-in-files.png"))
        }
    }
}
