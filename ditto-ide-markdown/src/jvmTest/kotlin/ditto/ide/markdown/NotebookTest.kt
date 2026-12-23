package ditto.ide.markdown

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentPanel
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.DocumentKeys
import ditto.ide.ProjectFindState
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.EditKind
import ditto.ide.code.Themes
import ditto.ide.code.onUi
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.awt.event.InputEvent.CTRL_DOWN_MASK
import java.awt.event.InputEvent.SHIFT_DOWN_MASK
import java.awt.event.KeyEvent.VK_ENTER
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Markdown's code blocks that run: kotl's, as one program, their results under them; a document never run stays as it was. */
class NotebookTest {
    private val theme = Themes.DITTO_DARK
    private val text = "# Sums\n\nSome text.\n\n```kotl\nval a = 20\nprintln(\"first\")\n```\n\n```kotlin\nval notRun = 1\n```\n\n```kotl\nprintln(\"second\")\na + 22\n```\n\nAfter.\n"

    private fun pixels(image: Image): Array<IntArray> {
        val bitmap = Bitmap.makeFromImage(image)
        return Array(bitmap.height) { y -> IntArray(bitmap.width) { x -> bitmap.getColor(x, y) } }
    }

    private fun save(scene: CodeScene, image: Image, name: String) {
        System.getProperty("ditto.ide.captures")?.let { scene.save(image, Path.of(it).createDirectories().resolve("$name.png")) }
    }

    @Test
    fun onlyBlocksALanguageRunsAreFound() {
        val found = Notebook.fences(text)
        assertEquals(listOf("kotl", "kotl"), found.map { it.word })
        assertEquals("val a = 20\nprintln(\"first\")\n", found[0].code)
        assertEquals(text.indexOf("```kotl"), found[0].start)
        assertNull(Notebook.runnerOf("kotlin"))
        assertNull(Notebook.runnerOf("nothing-names-this"))
    }

    @Test
    fun aDocumentNeverRunDrawsAsItDoesWithoutANotebook() {
        fun draw(notebook: Boolean): Array<IntArray> {
            val editor = CodeEditor(text, MarkdownLanguage)
            return CodeScene(editor, theme, 900, 700, content = { focus -> MarkdownLive(editor, theme, Modifier, focusRequester = focus, cells = if (notebook) Notebook(editor) else null) }).use { scene ->
                // The caret in the heading: in no block.
                editor.selectOne(editor.buffer.placeOf(0))
                scene.frames(3)
                pixels(scene.render())
            }
        }
        // Kotlin's colours come to a block once its grammar is read, whenever that is: the same before or after.
        val before = draw(false)
        val with = draw(true)
        val after = draw(false)
        assertTrue(with.contentDeepEquals(before) || with.contentDeepEquals(after), "not a pixel differs before a block is run")
    }

    /** The document as the program shows it, its bar and its keys (the defaults) with it. */
    private fun inProgram(text: String, height: Int = 800, test: (CodeScene, CodeDocument, Notebook) -> Unit) {
        val directory = Files.createTempDirectory("ditto-notebook")
        val documents = CodeDocuments(object : CodeHost {
            override val root: FilePath get() = directory.filePath
            override val sourceDirectory: FilePath? get() = null
            override val log: CodeLog = object : CodeLog {
                override fun info(message: String) = Unit
                override fun warning(message: String) = Unit
                override fun error(message: String, failure: Throwable?) = Unit
            }
            override fun show(document: CodeDocument) = Unit
            override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
            override val keys = DocumentKeys({ null }) { action, chord -> chord in action.defaults }
        })
        try {
            val document = assertNotNull(documents.openFile(directory.resolve("notes.md").also { it.writeText(text) }.filePath))
            CodeScene(document.editor, theme, 900, height, content = { CodeDocumentPanel(documents, document) }).use { scene ->
                onUi { document.takeKeyboard() }
                scene.frames(3)
                test(scene, document, MarkdownModule.notebook(document))
            }
        } finally {
            onUi { documents.close() }
            directory.toFile().deleteRecursively()
        }
    }

    private fun CodeScene.caret(at: String, plus: Int = 0) {
        onUi { editor.selectOne(editor.buffer.placeOf(editor.text.indexOf(at) + plus)) }
        frames(3)
    }

    private fun CodeScene.done(notebook: Notebook, fence: Int) = renderUntil("the run done", limitSeconds = 30) { !notebook.running && notebook.ranAt(fence)?.run?.let { it.value != null || it.error != null } == true }

    private val second = text.lastIndexOf("```kotl")

    @Test
    fun ctrlEnterRunsTheCaretsBlockWithThoseAboveIt() = inProgram(text) { scene, document, notebook ->
        assertFalse(notebook.started)
        scene.caret("a + 22")
        scene.key(VK_ENTER, CTRL_DOWN_MASK)
        scene.done(notebook, second)
        assertEquals(text, document.editor.text, "the key ran it and typed nothing")
        val first = assertNotNull(notebook.ranAt(text.indexOf("```kotl")))
        assertEquals("first\n", first.run.output)
        assertNull(first.run.value)
        val last = assertNotNull(notebook.ranAt(second))
        assertEquals("second\n", last.run.output)
        assertEquals("42", last.run.value)
        assertNull(notebook.ranAt(text.indexOf("```kotlin")))
        scene.frames(3)
        save(scene, scene.render(), "notebook-program")
    }

    @Test
    fun shiftEnterRunsTheBlockAndGoesToTheNextWhichNeverRan() = inProgram(text) { scene, document, notebook ->
        scene.caret("val a = 20", 3)
        scene.key(VK_ENTER, SHIFT_DOWN_MASK)
        scene.renderUntil("the first block's result", limitSeconds = 30) { notebook.ranAt(text.indexOf("```kotl"))?.run?.output == "first\n" }
        assertEquals(document.editor.buffer.placeOf(text.indexOf("println(\"second\")")), document.editor.primary.caret)
        assertNull(notebook.ranAt(second), "the next only has the caret")
        scene.frames(3)
        // At the last there is no next: it runs and the caret stays.
        val at = document.editor.primary.caret
        scene.key(VK_ENTER, SHIFT_DOWN_MASK)
        scene.done(notebook, second)
        assertEquals(at, document.editor.primary.caret)
        assertEquals(text, document.editor.text)
    }

    @Test
    fun theRunKeysStayMarkdownsOutsideABlockThatRuns() = inProgram(text) { scene, document, notebook ->
        for (outside in listOf("Some text.", "val notRun")) {
            val before = document.editor.text
            scene.caret(outside, 4)
            assertFalse(notebook.canRunAtCaret)
            scene.key(VK_ENTER, SHIFT_DOWN_MASK)
            scene.frames(2)
            assertFalse(notebook.started, "nothing ran")
            assertTrue(document.editor.text != before, "Shift+Enter broke the line as it does in Markdown")
        }
        scene.caret("val a = 20")
        assertTrue(notebook.canRunAtCaret)
        assertEquals(document.editor.text.indexOf("```kotl"), notebook.caret)
    }

    /** Where, by its rows of pixels, something of [colour] differs between two pictures of the scene. */
    private fun differ(a: Array<IntArray>, b: Array<IntArray>, xs: IntRange): List<Int> = a.indices.filter { y -> xs.any { a[y][it] != b[y][it] } }

    @Test
    fun theRunButtonShowsUnderThePointerAndRunsItsBlock() = inProgram(text) { scene, _, notebook ->
        scene.caret("# Sums")
        val still = pixels(scene.render())
        // Its place, left of the copy button's, from the block's text.
        val block = scene.y("println(\"second\")")
        scene.move(290f, block)
        scene.move(300f, block)
        scene.frames(2)
        val over = pixels(scene.render())
        val rows = differ(still, over, 780..830)
        assertTrue(rows.isNotEmpty() && rows.all { it > block - 24 && it < block + 40 }, "the button shows on this block alone: rows $rows")
        val run = (rows.first() + rows.last()) / 2f
        scene.move(805f, run)
        scene.frames(2)
        scene.click(805f, run)
        scene.done(notebook, second)
        assertEquals("42", notebook.ranAt(second)?.run?.value)
        // From the first run on every block that can run shows it.
        scene.move(300f, 795f)
        scene.frames(3)
        val ran = pixels(scene.render())
        val first = scene.y("val a = 20")
        assertTrue(differ(still, ran, 780..830).any { it > first - 24 && it < first + 40 })
    }

    @Test
    fun aBlockUnderAStillPointerAsTheTextScrollsShowsNoButton() = inProgram((1..40).joinToString("\n") { "Text $it.\n\n```kotl\nval a$it = $it\n```\n" }) { scene, _, _ ->
        scene.caret("Text 1.")
        scene.move(300f, 400f)
        scene.frames(3)
        val strip = 780..830
        repeat(12) {
            scene.wheel(1f, 300f, 400f)
            scene.frames(3)
            val picture = pixels(scene.render())
            // Between the bar over the document and the one under it.
            val icon = (40..770).sumOf { y -> strip.count { x -> picture[y][x] and 0xFFFFFF > 0x505050 } }
            assertEquals(0, icon, "a Run button shows after $it notches")
        }
    }

    @Test
    fun runAllAndStopInTheBar() = inProgram("```kotl\nval a = 1\na\n```\n\n```kotl\nprintln(\"going\")\nvar i = 0\nwhile (true) { i++ }\n```\n\n```kotl\n3\n```\n") { scene, document, notebook ->
        val text = document.editor.text
        val loop = text.indexOf("```kotl", 5)
        scene.caret("val a")
        scene.key(VK_ENTER, CTRL_DOWN_MASK)
        scene.done(notebook, 0)
        scene.frames(3)
        save(scene, scene.render(), "notebook-bar")
        scene.click(BAR_BUTTON, BAR_Y)
        // What it printed shows while it runs.
        scene.renderUntil("the endless block's output", limitSeconds = 30) { notebook.running && notebook.ranAt(loop)?.run?.output == "going\n" }
        scene.frames(3)
        save(scene, scene.render(), "notebook-running")
        scene.click(BAR_BUTTON, BAR_Y)
        scene.renderUntil("the run stopped", limitSeconds = 10) { !notebook.running }
        val stopped = assertNotNull(notebook.ranAt(loop)).run
        assertEquals("Stopped", stopped.error?.message)
        assertEquals("going\n", stopped.output)
        assertEquals("1", notebook.ranAt(0)?.run?.value)
        assertNull(notebook.ranAt(text.lastIndexOf("```kotl")), "what follows the block stopped did not run")
    }

    @Test
    fun aBlockUnderOneThatFailsSaysItDidNotRun() = inProgram("```kotl\nnothing\n```\n\n```kotl\n3\n```\n") { scene, document, notebook ->
        scene.caret("3")
        scene.key(VK_ENTER, CTRL_DOWN_MASK)
        val below = document.editor.text.lastIndexOf("```kotl")
        scene.done(notebook, below)
        assertNotNull(notebook.ranAt(0)?.run?.error)
        assertEquals("Not run: a block above it failed", notebook.ranAt(below)?.run?.error?.message)
    }

    @Test
    fun resultsMoveWithTheirBlocksAndAreOldOnceTheirCodeIsAnother() = inProgram(text) { scene, document, notebook ->
        val editor = document.editor
        fun type(at: String, typed: String) {
            scene.caret(at)
            onUi { editor.replaceEach(EditKind.TYPING) { CodeEditor.Replacement(it.caret, it.caret, typed) } }
        }
        fun last() = notebook.ranAt(editor.text.lastIndexOf("```kotl"))
        scene.caret("a + 22")
        scene.key(VK_ENTER, CTRL_DOWN_MASK)
        scene.done(notebook, second)
        type("Some text.", "More.\n\n")
        scene.frames(20)
        assertEquals("42", last()?.run?.value)
        assertEquals(false, last()?.old)
        val moved = pixels(scene.render())
        // A block typed above it, which it would run after.
        type("Some text.", "```kotl\nval b = 2\n```\n\n")
        scene.renderUntil("the result old") { last()?.old == true }
        scene.frames(3)
        assertFalse(moved.contentDeepEquals(pixels(scene.render())))
        onUi { editor.undo.undo() }
        scene.renderUntil("the result its code's again") { last()?.old == false }
        // Code changed in the block above.
        type("val a = 20", " ")
        scene.renderUntil("the result below old too") { last()?.old == true && notebook.ranAt(editor.text.indexOf("```kotl"))?.old == true }
    }

    @Test
    fun aLongOutputShowsItsEnd() = inProgram("```kotl\nfor (i in 1..5000) println(\"line \" + i)\n7\n```\n") { scene, _, notebook ->
        scene.caret("for")
        scene.key(VK_ENTER, CTRL_DOWN_MASK)
        scene.done(notebook, 0)
        assertEquals(5000, notebook.ranAt(0)?.run?.output?.lines()?.count { it.isNotEmpty() })
        scene.frames(3)
        save(scene, scene.render(), "notebook-long")
    }

    /** The middle of the line holding [code], in the scene. */
    private fun CodeScene.y(code: String): Float = onUi { (editor.keyboardIn as LiveState).let { live -> live.caretRect(editor.buffer.placeOf(editor.text.indexOf(code)))!!.center.y + live.root!!.positionInRoot().y } }

    private companion object {
        /** Run all's place in the bar over the document, and Stop's. */
        const val BAR_BUTTON = 860f
        const val BAR_Y = 18f
    }
}
