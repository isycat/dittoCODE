package ditto.ide.markdown

import androidx.compose.ui.Modifier
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Themes
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent.VK_ENTER
import java.nio.file.Path
import kotlin.io.path.createDirectories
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

    @Test
    fun runningABlockRunsThoseAboveItAndPutsResultsUnderThem() {
        val editor = CodeEditor(text, MarkdownLanguage)
        val notebook = Notebook(editor)
        CodeScene(editor, theme, 900, 800, content = { focus ->
            notebook.scope = androidx.compose.runtime.rememberCoroutineScope()
            MarkdownLive(editor, theme, Modifier, focusRequester = focus, cells = notebook)
        }).use { scene ->
            editor.selectOne(editor.buffer.placeOf(0))
            scene.frames(3)
            val before = pixels(scene.render())
            assertFalse(notebook.started)
            val second = text.lastIndexOf("```kotl")
            notebook.run(second + 10)
            scene.renderUntil("the run done") { notebook.started && !notebook.running && notebook.ranAt(second) != null }
            val first = assertNotNull(notebook.ranAt(text.indexOf("```kotl")))
            assertEquals("first\n", first.run.output)
            assertNull(first.run.value)
            val last = assertNotNull(notebook.ranAt(second))
            assertEquals("second\n", last.run.output)
            assertEquals("42", last.run.value)
            assertNull(notebook.ranAt(text.indexOf("```kotlin")))
            scene.frames(3)
            val image = scene.render()
            save(scene, image, "notebook-run")
            assertFalse(before.contentDeepEquals(pixels(image)), "the results show")

            // Text typed above moves the results with their blocks; code changed in a block makes its result old.
            editor.selectOne(editor.buffer.placeOf(text.indexOf("Some text.")))
            editor.replaceEach(ditto.ide.code.EditKind.TYPING) { ditto.ide.code.CodeEditor.Replacement(it.caret, it.caret, "More.\n\n") }
            val moved = editor.text.lastIndexOf("```kotl")
            val still = assertNotNull(notebook.ranAt(moved))
            assertEquals("42", still.run.value)
            assertFalse(notebook.stale(still, "println(\"second\")\na + 22\n"))
            assertTrue(notebook.stale(still, "println(\"second\")\na + 23\n"))
            editor.selectOne(editor.buffer.placeOf(editor.text.indexOf("val a = 20")))
            editor.replaceEach(ditto.ide.code.EditKind.TYPING) { ditto.ide.code.CodeEditor.Replacement(it.caret, it.caret, " ") }
            assertTrue(notebook.stale(assertNotNull(notebook.ranAt(editor.text.lastIndexOf("```kotl"))), "println(\"second\")\na + 22\n"), "a block below one changed is old too")
        }
    }

    @Test
    fun theRunKeysAreHeardOnlyWithTheCaretInABlockThatRuns() {
        val editor = CodeEditor(text, MarkdownLanguage)
        val notebook = Notebook(editor)
        CodeScene(editor, theme, 900, 800, content = { focus ->
            notebook.scope = androidx.compose.runtime.rememberCoroutineScope()
            MarkdownLive(editor, theme, Modifier, focusRequester = focus, cells = notebook)
        }).use { scene ->
            // In text: no block is the caret's, so Shift+Enter and Ctrl+Enter stay Markdown's own.
            editor.selectOne(editor.buffer.placeOf(text.indexOf("Some text.") + 4))
            scene.frames(3)
            assertFalse(notebook.canRunAtCaret)
            scene.key(VK_ENTER, java.awt.event.InputEvent.SHIFT_DOWN_MASK)
            scene.frames(2)
            assertFalse(notebook.started, "nothing ran")
            assertTrue(editor.text != text, "Shift+Enter broke the line as it does in Markdown")
            // In a block of a language that does not run: the same.
            editor.selectOne(editor.buffer.placeOf(editor.text.indexOf("val notRun")))
            scene.frames(3)
            assertFalse(notebook.canRunAtCaret)
            // In a kotl block: the block is the caret's.
            editor.selectOne(editor.buffer.placeOf(editor.text.indexOf("val a = 20")))
            scene.frames(3)
            assertTrue(notebook.canRunAtCaret)
            assertEquals(editor.text.indexOf("```kotl"), notebook.caret)
        }
    }
}
