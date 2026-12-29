package ditto.ide.markdown

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import ditto.ide.BlockError
import ditto.ide.BlockRun
import ditto.ide.BlockValue
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentPanel
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.DocumentKeys
import ditto.ide.ProjectFindState
import ditto.ide.code.COMMAND_MASK
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Themes
import ditto.ide.code.onUi
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.awt.event.InputEvent.SHIFT_DOWN_MASK
import java.awt.event.KeyEvent.VK_ENTER
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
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

    private fun inProgram(text: String, height: Int = 800, test: (CodeScene, CodeDocument, Notebook) -> Unit) = markdownInProgram(text, height, test)

    private fun CodeScene.caret(at: String, plus: Int = 0) {
        onUi { editor.selectOne(editor.buffer.placeOf(editor.text.indexOf(at) + plus)) }
        frames(3)
    }

    private fun CodeScene.until(written: String) = renderUntil("written: $written", limitSeconds = 30) { written in editor.text }

    /** Waits for the completion list, which another thread answers for, to offer [text], and says what it offers. */
    private fun CodeScene.offered(notebook: Notebook, text: String): List<String> {
        fun offers() = notebook.assist?.completion?.open?.offers.orEmpty().map { it.text }
        renderUntil("$text offered", limitSeconds = 30) { text in offers() }
        return offers()
    }

    /** What a block that printed or gave [text] has under it. */
    private fun output(text: String) = "\n\n<!-- output -->\n```\n$text\n```\n<!-- /output -->\n"

    private val sum = "a + 22\n```"

    @Test
    fun ctrlEnterRunsTheCaretsBlockWithThoseAboveIt() = inProgram(text) { scene, document, notebook ->
        assertFalse(notebook.started)
        scene.caret("a + 22")
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until(output("second\n42"))
        val editor = document.editor
        assertEquals(text.replace("$sum\n", sum + output("second\n42")), editor.text, "what the block did is written under it, and nothing else")
        assertEquals(editor.buffer.placeOf(text.indexOf("a + 22")), editor.primary.caret)
        scene.frames(3)
        save(scene, scene.render(), "notebook-program")
    }

    @Test
    fun shiftEnterRunsTheBlockAndGoesToTheNextWhichNeverRan() = inProgram(text) { scene, document, _ ->
        scene.caret("val a = 20", 3)
        scene.key(VK_ENTER, SHIFT_DOWN_MASK)
        scene.renderUntil("the first block's result", limitSeconds = 30) { output("first") in document.editor.text }
        assertEquals(document.editor.buffer.placeOf(document.editor.text.indexOf("println(\"second\")")), document.editor.primary.caret)
        assertFalse("42" in document.editor.text, "the next only has the caret")
        scene.frames(3)
        // At the last there is no next: it runs and the caret stays.
        val at = document.editor.primary.caret
        scene.key(VK_ENTER, SHIFT_DOWN_MASK)
        scene.renderUntil("the last block's result", limitSeconds = 30) { output("second\n42") in document.editor.text }
        assertEquals(at.column, document.editor.primary.caret.column)
        assertTrue("println(\"second\")" in document.editor.buffer.line(document.editor.primary.caret.line))
    }

    @Test
    fun aRunKeyPressedAtOnceAfterTheCaretMovedRunsTheBlockItMovedTo() = inProgram(text) { scene, document, _ ->
        val editor = document.editor
        scene.caret("val a = 20")
        // No frame between: the view still draws the caret, and the Run button, in the first block.
        onUi { editor.selectOne(editor.buffer.placeOf(editor.text.indexOf("a + 22"))) }
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until(output("second\n42"))
    }

    @Test
    fun theRunKeysStayMarkdownsOutsideABlockThatRuns() = inProgram(text) { scene, document, notebook ->
        for (outside in listOf("Some text.", "val notRun")) {
            val before = document.editor.text
            scene.caret(outside, 4)
            assertNull(notebook.blockAtCaret())
            scene.key(VK_ENTER, SHIFT_DOWN_MASK)
            scene.frames(2)
            assertFalse(notebook.started, "nothing ran")
            assertTrue(document.editor.text != before, "Shift+Enter broke the line as it does in Markdown")
        }
        scene.caret("val a = 20")
        assertEquals(document.editor.text.indexOf("```kotl"), notebook.blockAtCaret())
    }

    /** Where, by its rows of pixels, something of [colour] differs between two pictures of the scene. */
    private fun differ(a: Array<IntArray>, b: Array<IntArray>, xs: IntRange): List<Int> = a.indices.filter { y -> xs.any { a[y][it] != b[y][it] } }

    @Test
    fun theRunButtonShowsUnderThePointerAndRunsItsBlock() = inProgram(text) { scene, _, _ ->
        scene.caret("# Sums")
        val still = pixels(scene.render())
        // Its place, left of the copy button's, from the block's text.
        val block = scene.y("println(\"second\")")
        scene.move(290f, block)
        scene.move(300f, block)
        scene.frames(2)
        val over = pixels(scene.render())
        val rows = differ(still, over, 816..838)
        assertTrue(rows.isNotEmpty() && rows.all { it > block - 24 && it < block + 40 }, "the button shows on this block alone: rows $rows")
        val run = (rows.first() + rows.last()) / 2f
        scene.move(828f, run)
        scene.frames(2)
        scene.click(828f, run)
        scene.until(output("second\n42"))
        // From the first run on every block that can run shows it.
        scene.move(300f, 795f)
        scene.frames(3)
        val ran = pixels(scene.render())
        val first = scene.y("val a = 20")
        assertTrue(differ(still, ran, 816..838).any { it > first - 24 && it < first + 40 })
    }

    @Test
    fun aBlockUnderAStillPointerAsTheTextScrollsShowsNoButton() = inProgram((1..40).joinToString("\n") { "Text $it.\n\n```kotl\nval a$it = $it\n```\n" }) { scene, _, _ ->
        scene.caret("Text 1.")
        scene.move(300f, 400f)
        scene.frames(3)
        val strip = 816..838
        repeat(12) {
            scene.wheel(1f, 300f, 400f)
            scene.frames(3)
            val picture = pixels(scene.render())
            // Between what floats over the document and over its foot.
            val icon = (40..740).sumOf { y -> strip.count { x -> picture[y][x] and 0xFFFFFF > 0x505050 } }
            assertEquals(0, icon, "a Run button shows after $it notches")
        }
    }

    @Test
    fun theLastLineScrollsClearOfTheBar() = inProgram("```kotl\nval a = 1\na\n```\n\n" + (1..60).joinToString("\n\n") { "Oak and fir and birch stand along the whole of the road, and more of them each year, tree $it." }) { scene, _, _ ->
        scene.caret("val a")
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until(output("1"))
        // Left of the bar, from the foot up.
        fun text(above: IntRange): Boolean {
            val picture = pixels(scene.render())
            val foot = picture.size
            return above.any { y -> (32..260).map { x -> picture[foot - y][x] }.distinct().size > 5 }
        }
        // The output may still be coming into the view, which then is no longer at its end: scrolled on until it is.
        scene.renderUntil("the last line just over the bar's room", limitSeconds = 20) {
            scene.wheel(1000f, 300f, 400f)
            scene.frames(3)
            !text(1..69) && text(70..100)
        }
        save(scene, scene.render(), "notebook-end")
    }

    @Test
    fun runAllAndStopInTheBar() = inProgram("```kotl\nval a = 1\na\n```\n\n```kotl\nprintln(\"going\")\nvar i = 0\nwhile (true) { i++ }\n```\n\n```kotl\n3\n```\n") { scene, document, notebook ->
        scene.caret("val a")
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until(output("1"))
        scene.frames(3)
        save(scene, scene.render(), "notebook-bar")
        scene.click(BAR_BUTTON, BAR_Y)
        scene.renderUntil("the endless block running", limitSeconds = 30) { notebook.running }
        scene.frames(3)
        save(scene, scene.render(), "notebook-running")
        scene.click(BAR_BUTTON, BAR_Y)
        scene.renderUntil("the run stopped", limitSeconds = 10) { !notebook.running }
        scene.until("<!-- output -->\n```\ngoing\n```\n\n> [!CAUTION]\n> Error, line 3: Stopped\n<!-- /output -->\n")
        assertTrue(output("1") in document.editor.text)
        assertTrue(document.editor.text.endsWith("```kotl\n3\n```\n"), "what follows the block stopped did not run")
    }

    @Test
    fun aBlockUnderOneThatFailsSaysItDidNotRun() = inProgram("```kotl\nnothing\n```\n\n```kotl\n3\n```\n") { scene, document, _ ->
        scene.caret("3")
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until("> [!CAUTION]\n> Error: not run, as a block above it failed\n")
        assertTrue("> [!CAUTION]\n> Error, line 1: " in document.editor.text.substringBefore("```kotl\n3"), document.editor.text)
        scene.frames(3)
        save(scene, scene.render(), "notebook-error")
        // Put right, the notes are gone.
        onUi { document.editor.change(EditKind.OTHER, listOf(CodeEditor.Replacement(Place(1, 0), Place(1, 7), "1")), listOf(ditto.ide.code.Selection(Place(1, 0)))) }
        onUi { MarkdownModule.notebook(document).run(null) }
        scene.renderUntil("the run done", limitSeconds = 30) { document.editor.text == "```kotl\n1\n```" + output("1") + "\n```kotl\n3\n```" + output("3") }
    }

    @Test
    fun textChangedDuringARunKeepsWhatWasTypedAndItsOutputsTheirBlocks() = inProgram("Top.\n\n```kotl\nvar i = 0\nwhile (i < 20000) { i++ }\ni\n```\n\n```kotl\n7\n```\n") { scene, document, notebook ->
        val editor = document.editor
        // In one go: what the run did is written on the same thread, so never before the typing, however fast the machine.
        onUi {
            notebook.run(null)
            for ((at, typed) in listOf("Top." to "Typed ", "7" to "4")) {
                editor.selectOne(editor.buffer.placeOf(editor.text.indexOf(at)))
                editor.replaceEach(EditKind.TYPING) { CodeEditor.Replacement(it.caret, it.caret, typed) }
            }
        }
        scene.until(output("20000"))
        assertEquals("Typed Top.\n\n```kotl\nvar i = 0\nwhile (i < 20000) { i++ }\ni\n```" + output("20000") + "\n```kotl\n47\n```\n", editor.text, "a block whose code is another now did not run")
        assertEquals(editor.buffer.placeOf(editor.text.indexOf("47") + 1), editor.primary.caret)
    }

    @Test
    fun aLongOutputShowsItsEnd() = inProgram("```kotl\nfor (i in 1..5000) println(\"line \" + i)\n7\n```\n") { scene, document, _ ->
        scene.caret("for")
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until("line 5000\n7\n```\n<!-- /output -->")
        assertTrue("<!-- output -->\n```\n… 4001 earlier lines left out\nline 4002\n" in document.editor.text)
    }

    @Test
    fun completionInABlockKnowsTheBlocksAboveOnceTheDocumentWasRun() = inProgram("```kotl\nval pineapples = 3\n```\n\nText.\n\n1. In a list:\n\n   ```kotl\n   pineapples\n   \n   ```\n") { scene, document, notebook ->
        val editor = document.editor
        scene.caret("pineapples\n   \n", "pineapples\n   ".length)
        scene.type("pin")
        scene.frames(3)
        assertNull(notebook.assist, "nothing is offered, or made, before a run")
        onUi { document.commands.complete!!() }
        assertEquals("pineapples", scene.offered(notebook, "pineapples").first(), "asked for, it is")
        scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
        assertNull(notebook.assist?.completion?.open)
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.renderUntil("the run done", limitSeconds = 30) { "CAUTION" in editor.text }
        scene.type("e")
        assertEquals("pineapples", scene.offered(notebook, "pineapples").first())
        scene.frames(3)
        save(scene, scene.render(), "notebook-completion")
        scene.key(VK_ENTER)
        scene.frames(3)
        assertNull(notebook.assist?.completion?.open)
        assertTrue("   pineapples\n   pineapples\n   ```" in editor.text, editor.text)
        // Outside a block nothing is offered.
        scene.caret("Text.")
        scene.type("pin")
        scene.frames(3)
        assertNull(notebook.assist?.completion?.open)
    }

    @Test
    fun aProblemIsUnderlinedInItsBlockAndSaysWhatItIsUnderThePointer() = inProgram(text) { scene, document, notebook ->
        scene.caret("a + 22")
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until(output("second\n42"))
        scene.frames(20)
        assertEquals(0, notebook.assist!!.problems.size)
        onUi { document.editor.replaceEach(EditKind.TYPING) { CodeEditor.Replacement(it.caret, it.caret, "apples + ") } }
        scene.renderUntil("the problem") { notebook.assist!!.problems.size == 1 }
        val at = document.editor.text.indexOf("apples")
        assertEquals(document.editor.buffer.placeOf(at), notebook.assist!!.problems.toList().single().start)
        val y = scene.y("apples")
        scene.move(60f, y)
        scene.move(62f, y)
        scene.frames(40)
        save(scene, scene.render(), "notebook-problem")
        assertTrue("apples" in (document.editor.keyboardIn as LiveState).problem?.message.orEmpty())
    }

    @Test
    fun theSourceBesideThePreviewRunsAndCompletesToo() = inProgram(text) { scene, document, notebook ->
        val editor = document.editor
        onUi { document.modes!!.choose(com.isycat.editormodule.ui.DocumentMode.Split) }
        scene.frames(3)
        onUi { document.takeKeyboard() }
        scene.caret("a + 22")
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until(output("second\n42"))
        assertEquals(text.replace("$sum\n", sum + output("second\n42")), editor.text, "the key ran it and typed nothing")
        scene.caret("println(\"second\")")
        scene.type("prin")
        scene.offered(notebook, "println")
        scene.frames(3)
        save(scene, scene.render(), "notebook-split")
        scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
        assertNull(notebook.assist?.completion?.open)
        // The source alone shows no results, so its keys stay the editor's.
        onUi { document.modes!!.choose(com.isycat.editormodule.ui.DocumentMode.Source) }
        scene.frames(3)
        onUi { document.takeKeyboard() }
        val before = editor.text
        scene.key(VK_ENTER, java.awt.event.InputEvent.SHIFT_DOWN_MASK)
        scene.frames(3)
        assertNotEquals(before, editor.text)
    }

    @Test
    fun aListOfThingsIsATable() = inProgram(TRIP) { scene, document, notebook ->
        scene.caret("costs.sort")
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until("| Hostel      |  780 |      3 |")
        onUi { notebook.run(null) }
        scene.renderUntil("the run done", limitSeconds = 30) { "1535" in document.editor.text }
        scene.caret("# Weekend")
        scene.frames(3)
        save(scene, scene.render(), "notebook-table")
    }

    private fun CodeScene.ctrlEnterAt(at: String, done: () -> Boolean) {
        caret(at)
        key(VK_ENTER, COMMAND_MASK)
        renderUntil("the run done", limitSeconds = 30) { done() }
        frames(3)
    }

    @Test
    fun whatABlockDidIsReplacedByItsNextRunAndGoesWithOneUndo() = inProgram("```kotl\n1 + 1\n```\nText.\n") { scene, document, _ ->
        val editor = document.editor
        val before = editor.text
        scene.ctrlEnterAt("1 + 1") { output("2") in editor.text }
        val once = "```kotl\n1 + 1\n```" + output("2") + "Text.\n"
        assertEquals(once, editor.text)
        onUi { editor.undo.undo() }
        assertEquals(before, editor.text)
        onUi { editor.undo.redo() }
        scene.caret("1 + 1")
        scene.type("4")
        scene.ctrlEnterAt("41 + 1") { output("42") in editor.text }
        assertEquals(once.replace("1 + 1", "41 + 1").replace("\n2\n", "\n42\n"), editor.text)
        // Nothing to say any more: nothing stays.
        onUi { editor.change(EditKind.OTHER, listOf(CodeEditor.Replacement(Place(1, 0), Place(1, 6), "val x = 1")), listOf(ditto.ide.code.Selection(Place(1, 0)))) }
        scene.ctrlEnterAt("val x") { "output" !in editor.text }
        assertEquals("```kotl\nval x = 1\n```\nText.\n", editor.text)
    }

    @Test
    fun anOutputInAListOrAQuoteStaysInIt() = inProgram("1. One:\n\n   ```kotl\n   println(\"a\\n\\nb\")\n   ```\n2. Two\n\n> ```kotl\n> 3\n> ```\n") { scene, document, notebook ->
        val editor = document.editor
        scene.caret("Two")
        onUi { notebook.run(null) }
        scene.renderUntil("the run done", limitSeconds = 30) { "> 3\n> ```\n> <!--" in editor.text }
        val whole = "1. One:\n\n   ```kotl\n   println(\"a\\n\\nb\")\n   ```\n\n   <!-- output -->\n   ```\n   a\n\n   b\n   ```\n   <!-- /output -->\n2. Two\n\n> ```kotl\n> 3\n> ```\n>\n> <!-- output -->\n> ```\n> 3\n> ```\n> <!-- /output -->\n"
        assertEquals(whole, editor.text)
        // Run again it finds them there, and changes nothing.
        val revision = editor.revision
        onUi { notebook.run(null) }
        scene.renderUntil("the run done", limitSeconds = 30) { !notebook.running }
        scene.frames(3)
        assertEquals(revision, editor.revision)
    }

    @Test
    fun whatIsWrittenIsFoundAgainWhateverItHolds() {
        val table = BlockValue.Table(listOf("a|b", "n"), listOf(listOf("x_y *z* <b>", "1"), listOf("", "-2.5")))
        val runs = listOf(
            BlockRun("<!-- /output -->\n```\n````kotl\n1\n"),
            BlockRun("\n\n  spaced\n", BlockValue.Text("`tick`")),
            BlockRun(value = BlockValue.Text("two\nlines")),
            BlockRun(value = table),
            BlockRun("before\n", table),
            BlockRun("before\n", error = BlockError("`a_b` is *not* <declared>\n  at <!-- /output -->", 2)),
            BlockRun("before\n", BlockValue.Markdown("# Title\n\n- one\n- **two**\n\n<div>\nhtml")),
            BlockRun(value = BlockValue.Markdown("text right above\n===")),
        ) + listOf("```kotl\nopen", "<!-- open", "a\n\n<!-- /output -->\n\nb", "<!-- output -->").map { BlockRun(value = BlockValue.Markdown(it)) }
        for (run in runs) {
            val written = NotebookOutput.write(run).joinToString("\n")
            val document = "```kotl\n1\n```\n\n$written\nAfter.\n\n```kotl\n2\n```\n"
            val fences = Notebook.fences(document)
            assertEquals(listOf("1\n", "2\n"), fences.map { it.code }, written)
            val output = assertNotNull(fences.first().output, written)
            assertEquals(written, document.substring(output.first, output.last))
        }
        assertEquals(listOf("<!-- output -->", "| a\\|b           |    n |", "| -------------- | ---: |", "| x_y \\*z\\* \\<b> |    1 |", "|                | -2.5 |", "<!-- /output -->"), NotebookOutput.write(runs[3]))
        assertEquals("""> [!CAUTION]
            |> Error, line 2: `a_b` is \\*not\\* \\<declared>
            |> ```
            |>   at <!-- /output -->
            |> ```""".trimMargin("|").replace("\\\\", "\\"), NotebookOutput.write(runs[5]).drop(5).dropLast(1).joinToString("\n"))
        assertTrue("\n# Title\n\n- one\n- **two**\n\n<div>\nhtml\n\n<!-- /output -->" in NotebookOutput.write(runs[6]).joinToString("\n"))
        assertTrue(NotebookOutput.write(BlockRun()).isEmpty())
    }

    @Test
    fun aSavedOutputShowsOnOpeningWithNothingRun() {
        var saved = ""
        inProgram(TRIP) { scene, document, notebook ->
            scene.caret("# Weekend")
            onUi { notebook.run(null) }
            scene.renderUntil("the run done", limitSeconds = 30) { "1535" in document.editor.text }
            saved = document.editor.text
        }
        assertTrue("| Hostel      |  780 |      3 |" in saved, saved)
        inProgram(saved) { scene, document, notebook ->
            scene.caret("Three of us")
            scene.frames(5)
            save(scene, scene.render(), "notebook-saved")
            assertFalse(notebook.started)
            assertNull(notebook.assist)
            assertEquals(saved, document.editor.text)
        }
    }

    @Test
    fun theCommentsRoundAnOutputTakeNoRoomInTheLiveViewOrThePreview() {
        // Each form GitHub was seen to draw with the comments out of sight, no blank line between a comment and what it stands by.
        val sample = """# Output markers

```kotl
people.groupBy { it.city }
```

<!-- output -->
| City   | People |
|--------|--------|
| Berlin | 12     |
<!-- /output -->

Text after the table.

```kotl
a + 22
```
<!-- output -->
42
<!-- /output -->

## A heading after the value

```kotl
println(report)
```
<!-- output -->
```
name     count
# done
```
<!-- /output -->

- in a list

  ```kotl
  1 + 1
  ```
  <!-- output -->
  2
  <!-- /output -->

Last line.
"""
        val without = sample.lines().joinToString("\n") { if ("<!--" in it) "" else it }
        for (view in listOf("live", "preview")) {
            fun draw(text: String) = CodeEditor(text, MarkdownLanguage).let { editor ->
                CodeScene(editor, theme, 900, 1100, content = { focus -> if (view == "live") MarkdownLive(editor, theme, Modifier, focusRequester = focus) else MarkdownView(text, theme, Modifier) }).use { scene ->
                    editor.selectOne(editor.buffer.placeOf(text.length))
                    scene.frames(60)
                    val picture = scene.render()
                    if ("<!--" in text) save(scene, picture, "output-markers-$view")
                    pixels(picture)
                }
            }
            assertTrue(draw(sample).contentDeepEquals(draw(without)), "$view: as the same document without the comments")
        }
    }

    @Test
    fun theCaretPassesOverTheCommentsRoundAnOutput() = inProgram("```kotl\n1\n```\n\n<!-- output -->\n`1`\n<!-- /output -->\n\nEnd.\n") { scene, document, _ ->
        scene.caret("End.")
        val lines = ArrayList<Int>()
        repeat(3) {
            lines += document.editor.primary.caret.line
            scene.key(java.awt.event.KeyEvent.VK_UP)
            scene.frames(2)
        }
        assertEquals(listOf(8, 5, 1), lines, "from the text to the output to the code")
    }

    @Test
    fun theVariablesShowOnceAskedFor() {
        val trip = "# Weekend in Bergen\n\n```kotl\ndata class Cost(val what: String, val kr: Int)\n\nval budget = 5000\nval costs = listOf(Cost(\"Train\", 1398), Cost(\"Hotel\", 2450), Cost(\"Food\", 759))\nval byName: Map<String, Int> = mapOf(\"Train\" to 1398, \"Hotel\" to 2450)\nval total = costs.sumOf { it.kr }\nval note = \"Book the funicular\"\n```\n\n```kotl\nval left = budget - total\nleft\n```\n"
        inProgram(trip) { scene, document, notebook ->
            fun drawn() = pixels(scene.render())
            assertTrue(notebook.variables.isEmpty())
            scene.caret("left = budget")
            scene.key(VK_ENTER, COMMAND_MASK)
            scene.until(output("393"))
            assertEquals(listOf("budget", "costs", "byName", "total", "note", "left"), notebook.variables.getValue("kotl").map { it.name })
            scene.frames(3)
            val closed = drawn()
            scene.click(VARIABLES, BAR_Y)
            scene.move(60f, 300f)
            scene.frames(5)
            save(scene, scene.render(), "notebook-variables")
            val open = drawn()
            fun different(a: Array<IntArray>, b: Array<IntArray>) = a.indices.sumOf { y -> a[y].indices.count { a[y][it] != b[y][it] } }
            assertTrue(different(open, closed) > 10_000, "the list lies over the text")
            scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
            scene.renderUntil("Escape closed it", limitSeconds = 10) { different(drawn(), closed) < 3_000 }
            // The button closes it as it opened it.
            for (opens in listOf(true, false)) {
                scene.click(VARIABLES, BAR_Y)
                scene.move(60f, 300f)
                scene.renderUntil(if (opens) "it opened" else "it closed", limitSeconds = 10) { different(drawn(), closed) > 10_000 == opens }
                scene.frames(10)
                assertEquals(opens, different(drawn(), closed) > 10_000)
            }
            // A run that leaves none takes the button away.
            onUi { document.editor.setText("```kotl\nprintln(1)\n```\n", EditKind.OTHER) }
            scene.caret("println")
            scene.key(VK_ENTER, COMMAND_MASK)
            scene.until(output("1"))
            assertTrue(notebook.variables.isEmpty())
            // Drawn without it, so Run all is where it stands alone.
            scene.frames(3)
            scene.click(ALONE, BAR_Y)
            scene.frames(10)
            scene.type("x")
            assertTrue("xprintln" in document.editor.text, "the text has the keys after Run all")
        }
    }

    /** A picture all of [colour], as a PNG. */
    private fun png(colour: Int): String {
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(40, 30, java.awt.image.BufferedImage.TYPE_INT_RGB).also { image -> repeat(1200) { image.setRGB(it % 40, it / 40, colour) } }, "png", out)
        return java.util.Base64.getEncoder().encodeToString(out.toByteArray())
    }

    private fun draws(picture: String) = "import base64\nclass Photo:\n    def _repr_png_(self): return base64.b64decode('$picture')\nprint('drawn')\nPhoto()\n"

    private fun python() = listOf("python3", "python").any { ditto.ide.code.findProgram(it) != null }

    /** What [test] chooses in the preferences, kept nowhere. */
    private fun choosing(test: () -> Unit) {
        val before = ditto.ide.IdeSettings.current
        val dir = java.nio.file.Files.createTempDirectory("ditto-notebook")
        ditto.ide.IdeSettings.current = ditto.ide.CodeEditorSettings(inDitto = true, toolkit.files.Preferences(dir.resolve("editor")), dir.filePath, dir.filePath)
        try {
            test()
        } finally {
            ditto.ide.IdeSettings.current = before
        }
    }

    @Test
    fun aPictureABlockDrewIsWrittenIntoTheFile() {
        org.junit.jupiter.api.Assumptions.assumeTrue(python())
        val red = png(0xE03020)
        inProgram("```python\n${draws(red)}```\n") { scene, document, _ ->
            scene.caret("print(")
            scene.key(VK_ENTER, COMMAND_MASK)
            scene.until("```\n\n<!-- output -->\n```\ndrawn\n```\n\n![](data:image/png;base64,$red)\n<!-- /output -->\n")
            scene.renderUntil("the picture") { pixels(scene.render()).sumOf { row -> row.count { it and 0xFFFFFF == 0xE03020 } } == 1200 }
            val text = document.editor.text
            assertEquals(1, Notebook.fences(text).size)
        }
    }

    @Test
    fun aPictureInAFileOfItsOwnIsWrittenOverByItsBlocksNextRun() = choosing {
        org.junit.jupiter.api.Assumptions.assumeTrue(python())
        val (red, blue) = listOf(png(0xE03020), png(0x3050E0))
        MarkdownModule.PICTURES.choose(MarkdownModule.PICTURES_APART)
        inProgram("```python\n${draws(red)}```\n") { scene, document, _ ->
            fun file(name: String) = document.file.parent!!.resolve(name).let(ditto.ide.Disk::bytes)?.let { java.util.Base64.getEncoder().encodeToString(it) }
            fun count(colour: Int) = pixels(scene.render()).sumOf { row -> row.count { it and 0xFFFFFF == colour } }
            scene.caret("print(")
            scene.key(VK_ENTER, COMMAND_MASK)
            scene.until("```\n\n![](notes-1.png)\n<!-- /output -->\n")
            assertEquals(red, file("notes-1.png"))
            scene.renderUntil("the red picture") { count(0xE03020) == 1200 }
            val text = document.editor.text
            onUi { document.editor.setText(text.replace(red, blue), EditKind.OTHER) }
            scene.caret("print(")
            scene.key(VK_ENTER, COMMAND_MASK)
            scene.renderUntil("the blue picture", limitSeconds = 30) { count(0x3050E0) == 1200 }
            assertEquals(text.replace(red, blue), document.editor.text)
            assertEquals(blue, file("notes-1.png"))
            assertNull(file("notes-2.png"))
            // One the document names elsewhere too stays as it is.
            onUi { document.editor.setText(document.editor.text.replace(blue, red) + "\n![](notes-1.png)\n", EditKind.OTHER) }
            scene.caret("print(")
            scene.key(VK_ENTER, COMMAND_MASK)
            scene.until("![](notes-2.png)\n<!-- /output -->")
            assertEquals(blue, file("notes-1.png"))
        }
    }

    @Test
    fun insertingCodeAndTextBlocksBetweenBlocksNeverSplitsOutputAndUndoesCleanly() {
        val withOutput = "# Notebook\n\n```kotl\nval x = 1\n```\n\n<!-- output -->\n```\n1\n```\n<!-- /output -->\n\nAfter.\n"
        val editor = CodeEditor(withOutput, MarkdownLanguage)
        val notebook = Notebook(editor)
        val afterFence = withOutput.indexOf("```", withOutput.indexOf("val x = 1")) + 3
        notebook.insertBlock(afterFence, code = true)
        assertEquals(
            "# Notebook\n\n```kotl\nval x = 1\n```\n\n<!-- output -->\n```\n1\n```\n<!-- /output -->\n\n```kotl\n\n```\n\nAfter.\n",
            editor.text,
            "new kotl fence inserted after output, never splitting fence from output",
        )
        assertEquals("", editor.buffer.line(editor.primary.caret.line), "caret stands on the empty line inside the new fence")
        assertEquals("```kotl", editor.buffer.line(editor.primary.caret.line - 1))
        assertEquals("```", editor.buffer.line(editor.primary.caret.line + 1))

        assertNotNull(editor.undo.undo())
        assertEquals(withOutput, editor.text)

        notebook.insertBlock(withOutput.indexOf("After."), code = false)
        assertEquals(
            "# Notebook\n\n```kotl\nval x = 1\n```\n\n<!-- output -->\n```\n1\n```\n<!-- /output -->\n\n\n\nAfter.\n",
            editor.text,
        )
        assertEquals("", editor.buffer.line(editor.primary.caret.line))
        notebook.close()
    }

    @Test
    fun exportHtmlCleanMarkdownAndScriptsWorkAndWriteSiblingFiles() {
        val dir = Files.createTempDirectory("ditto-notebook-export")
        try {
            val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            Files.write(dir.resolve("chart.png"), png)
            val md = """
                # Report

                Intro with **bold** and ![chart](chart.png).

                ```kotl
                val a = 2
                a + 3
                ```

                <!-- output -->
                ```
                5
                ```
                <!-- /output -->

                > [!NOTE]
                > Helpful note.

                | Name | Value |
                | :--- | ---: |
                | a | 2 |

                ```kotl
                println(a * 10)
                ```

                <!-- output -->
                ```
                20
                ```
                <!-- /output -->
            """.trimIndent() + "\n"

            val clean = NotebookExport.stripOutputs(md)
            assertFalse("<!-- output -->" in clean)
            assertFalse("<!-- /output -->" in clean)
            assertTrue("val a = 2" in clean && "println(a * 10)" in clean && "> [!NOTE]" in clean)

            val kotl = NotebookExport.script(md, "kotl")
            assertEquals("val a = 2\na + 3\n\nprintln(a * 10)\n", kotl)

            val html = NotebookExport.html(md, title = "Report", base = dir.filePath)
            assertTrue(html.startsWith("<!DOCTYPE html>"))
            assertTrue("<h1>Report</h1>" in html)
            assertTrue("<strong>bold</strong>" in html)
            assertTrue("data:image/png;base64," in html, "local image inlined as base64 data URI")
            assertTrue("<div class=\"alert alert-note\">" in html)
            assertTrue("<table>" in html && "style=\"text-align:right\"" in html)
            assertFalse("<!-- output -->" in html)
            assertTrue("<code>5\n</code>" in html)

            val told = ArrayList<String>()
            val documents = CodeDocuments(object : CodeHost {
                override val root: FilePath get() = dir.filePath
                override val sourceDirectory: FilePath? get() = null
                override val log: CodeLog = object : CodeLog {
                    override fun info(message: String) = Unit
                    override fun warning(message: String) = Unit
                    override fun error(message: String, failure: Throwable?) = Unit
                }
                override fun show(document: CodeDocument) = Unit
                override val projectFind: ProjectFindState = ProjectFindState({ dir.filePath }, { emptyMap() }, { null })
                override fun tell(message: ditto.ide.CodeMessage): Boolean {
                    told += message.text
                    return true
                }
            })
            try {
                val file = dir.resolve("report.md").also { it.writeText(md) }
                val document = assertNotNull(documents.openFile(file.filePath))
                kotlinx.coroutines.runBlocking {
                    val outHtml = assertNotNull(NotebookExport.export(document, documents, NotebookExport.Kind.Html))
                    val outClean = assertNotNull(NotebookExport.export(document, documents, NotebookExport.Kind.CleanMarkdown))
                    val outScript = assertNotNull(NotebookExport.export(document, documents, NotebookExport.Kind.Script("kotl")))
                    assertEquals("report.html", outHtml.name)
                    assertEquals("report-clean.md", outClean.name)
                    assertEquals("report.kotl", outScript.name)
                    assertTrue(Files.readString(dir.resolve("report.html")).contains("<h1>Report</h1>"))
                    assertFalse(Files.readString(dir.resolve("report-clean.md")).contains("<!-- output -->"))
                    assertEquals(kotl, Files.readString(dir.resolve("report.kotl")))
                }
                assertEquals(listOf("Exported report.html", "Exported report-clean.md", "Exported report.kotl"), told)
            } finally {
                onUi { documents.close() }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun hoveringGapBetweenBlocksAfterRunShowsInsertSeamAndInsertsBlock() = inProgram(text) { scene, document, notebook ->
        scene.caret("val a = 20")
        scene.key(VK_ENTER, COMMAND_MASK)
        scene.until(output("first"))
        assertTrue(notebook.started)
        scene.frames(3)
        // "After." has lineHeight ~24 px (centre +12 px below its top) and a 16 px gap above it -> gap centre is -20 px.
        val afterY = scene.y("After.")
        val gapY = afterY - 20f
        val beforeHover = pixels(scene.render())
        scene.move(425f, gapY)
        scene.frames(3)
        val onHover = pixels(scene.render())
        save(scene, scene.render(), "notebook-insert-seam")
        val changed = differ(beforeHover, onHover, 350..550)
        assertTrue(changed.isNotEmpty(), "hovering the gap between blocks reveals the + Code / + Text seam")
        val pillY = (changed.first() + changed.last()) / 2f
        scene.click(425f, pillY)
        scene.frames(3)
        assertEquals(3, Notebook.fences(document.editor.text).size, "clicking + Code inserted a third runnable kotl block")
    }

    /** The middle of the line holding [code], in the scene. */
    private fun CodeScene.y(code: String): Float = onUi { (editor.keyboardIn as LiveState).let { live -> live.caretRect(editor.buffer.placeOf(editor.text.indexOf(code)))!!.center.y + live.root!!.positionInRoot().y } }

    private companion object {
        /** Run all's, Stop's and Variables' place in the bar over the foot of a document 800 high (with Export beside them). */
        const val BAR_BUTTON = 545f
        const val ALONE = 490f
        const val VARIABLES = 360f
        const val BAR_Y = 765f
    }
}

private val TRIP = """# Weekend in Bergen

Three of us, two nights. Prices in kroner.

```kotl
data class Cost(val what: String, val each: Int, val people: Int)

val costs = listOf(Cost("Train", 549, 3), Cost("Hostel", 780, 3), Cost("Fish market", 310, 2))
```

Dearest first:

```kotl
costs.sortedByDescending { it.each * it.people }
```

And what each of us owes:

```kotl
val total = costs.sumOf { it.each * it.people }
println("Total: ${'$'}total kr")
total / 3
```
"""

/** The document as the program shows it, its bar and its keys (the defaults) with it. */
internal fun markdownInProgram(text: String, height: Int = 800, test: (CodeScene, CodeDocument, Notebook) -> Unit) {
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
        CodeScene(document.editor, Themes.DITTO_DARK, 900, height, content = { CodeDocumentPanel(documents, document) }).use { scene ->
            onUi { document.takeKeyboard() }
            scene.frames(3)
            test(scene, document, MarkdownModule.notebook(document))
        }
    } finally {
        onUi { documents.close() }
        directory.toFile().deleteRecursively()
    }
}
