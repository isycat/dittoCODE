package ditto.ide.markdown

import toolkit.files.filePath
import ditto.ide.code.OffScreenScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.Dispatchers
import toolkit.ui.EditorTheme
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.CodeTheme
import ditto.ide.code.Place
import ditto.ide.code.VsCodeThemes
import ditto.ide.textmate.TextMateWarmup
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.event.KeyEvent.SHIFT_DOWN_MASK
import java.awt.event.KeyEvent.VK_BACK_SPACE
import java.awt.event.KeyEvent.VK_DOWN
import java.awt.event.KeyEvent.VK_UP
import java.awt.event.KeyEvent.VK_ENTER
import java.awt.event.KeyEvent.VK_LEFT
import java.awt.event.KeyEvent.VK_RIGHT
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Markdown edited as it reads: drawn as the preview draws it away from the caret, and typed into where it is drawn. */
class MarkdownLiveTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources")
    private val sample = resources.resolve("markdown/sample.md").readText()
    private val green: CodeTheme by lazy { VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null) }

    /**
     * Makes ready the grammars the sample's code blocks are coloured by, before any scene is drawn, so every frame is
     * coloured as the last: one made ready while a scene stands tells it so from the warm-up's own thread, and the
     * scene takes that up at its next frame ([OffScreenScene]).
     */
    private fun warm() {
        for (file in listOf("x.kt", "x.yaml", "x.md")) {
            val language = ditto.ide.code.Language.forFile(file)
            val textMate = green.textMate
            if (textMate != null && textMate.colours(language)) textMate.readyLexer(language) else language.readyLexer()
        }
        TextMateWarmup.settle()
    }

    /** [scene] drawn once [read] (a preview reads its text off the interface's thread; the live view as it composes), with its code coloured. */
    private fun settle(scene: OffScreenScene, read: () -> Boolean = { true }): Image {
        var time = 0L
        scene.render(time)
        scene.renderUntil("the sample read", { ++time * 16_666_667L }, done = read)
        scene.render(++time * 16_666_667L)
        TextMateWarmup.settle()
        repeat(10) { scene.render(++time * 16_666_667L) }
        return scene.render(++time * 16_666_667L)
    }

    private fun pixels(image: Image): IntArray {
        val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
        return IntArray(bitmap.width * bitmap.height) { bitmap.getColor(it % bitmap.width, it / bitmap.width) }
    }

    private fun save(image: Image, name: String) {
        val captures = CodeScene.captures ?: return
        val file = captures.resolve(name)
        file.parent.createDirectories()
        file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun awayFromTheCaretItIsThePreviewToThePixel() {
        warm()
        val editor = CodeEditor(sample, MarkdownLanguage)
        // The caret in plain text, which has no markup to show.
        editor.selectOne(editor.buffer.placeOf(sample.indexOf("Text with a footnote") + 2))
        val read = MarkdownViewState()
        val preview = OffScreenScene(1000, 1600, 1f) { MarkdownView(sample, green, Modifier, base = resources.resolve("markdown").filePath, state = read) }
        val live = OffScreenScene(1000, 1600, 1f) { MarkdownLive(editor, green, Modifier, base = resources.resolve("markdown").filePath) }
        try {
            val a = settle(preview) { read.readText == sample }
            val b = settle(live)
            save(a, "markdown-live-preview.png")
            save(b, "markdown-live-away.png")
            val pa = pixels(a)
            val pb = pixels(b)
            val differing = pa.indices.count { pa[it] != pb[it] }
            assertEquals(0, differing, "pixels that differ from the preview")
        } finally {
            preview.close()
            live.close()
        }
    }

    @Test
    fun ctrlHeldOverALinkShowsTheHandAndACtrlClickOpensIt() {
        warm()
        val text = "Read [the docs](https://example.com/docs) now.\n"
        val editor = CodeEditor(text, MarkdownLanguage)
        val opened = ArrayList<String>()
        CodeScene(editor, green, 900, 300, content = { focus: FocusRequester -> MarkdownLive(editor, green, Modifier, focusRequester = focus, onLink = { opened += it }) }).use { scene ->
            // The caret after the text, so the link's markup is hidden, as it reads.
            editor.selectOne(editor.buffer.placeOf(text.length - 1))
            scene.frames(3)
            val view = editor.rows as LiveState
            val on = view.caretRect(editor.buffer.placeOf(text.indexOf("the docs") + 5))
            val off = view.caretRect(editor.buffer.placeOf(text.indexOf("now") + 1))
            // No Ctrl: the I-beam, nothing shown.
            scene.move(on.left, on.center.y)
            scene.render()
            assertEquals(null, view.hoveredLink)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Text, view.pointerIcon)
            val plain = pixels(scene.render())
            // Ctrl pressed with the pointer still: the hand over the link, which is drawn as it was (underlined, as
            // every link is).
            scene.press(java.awt.event.KeyEvent.VK_CONTROL, java.awt.event.InputEvent.CTRL_DOWN_MASK)
            scene.renderUntil("the link shown") { view.hoveredLink != null }
            assertEquals("https://example.com/docs", view.hoveredLink?.second?.destination)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Hand, view.pointerIcon)
            val shown = scene.render()
            save(shown, "markdown-live-ctrl-link.png")
            assertTrue(pixels(shown).contentEquals(plain), "no second line under the link")
            // Ctrl held onto plain text: the I-beam, nothing shown.
            scene.move(off.left, off.center.y, ctrl = true)
            scene.render()
            assertEquals(null, view.hoveredLink)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Text, view.pointerIcon)
            // Back on the link, then Ctrl let go: it goes.
            scene.move(on.left, on.center.y, ctrl = true)
            scene.renderUntil("the link again") { view.hoveredLink != null }
            scene.release(java.awt.event.KeyEvent.VK_CONTROL)
            scene.render()
            assertEquals(null, view.hoveredLink)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Text, view.pointerIcon)
            assertTrue(pixels(scene.render()).contentEquals(plain), "as it was")
            // A Ctrl+click opens it.
            scene.drag(androidx.compose.ui.geometry.Offset(on.left, on.center.y), ctrl = true)
            assertEquals(listOf("https://example.com/docs"), opened)
        }
    }

    @Test
    fun aLongLineInACodeBlockStaysInsideTheBlockWhichScrollsSidewaysToTheCaret() {
        val long = "![Editor interface screenshot](C:\\Users\\someone\\pictures\\captures\\28593264-4fbe-4d9f-820a\\editor_interface_screenshot.png)"
        val text = "Before.\n\n```\n$long\n<!-- slide -->\n```\n\nAfter.\n"
        val (editor, scene) = live(text, 0, width = 500, height = 300)
        scene.use {
            scene.frames(5)
            val view = editor.rows as LiveState
            fun rightOfTheBlock(image: org.jetbrains.skia.Image): Int {
                val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
                val page = bitmap.getColor(bitmap.width - 1, 0)
                // The block ends 32 px before the view's right edge, as the page's padding puts it.
                return (bitmap.width - 30 until bitmap.width).sumOf { x -> (0 until bitmap.height).count { y -> bitmap.getColor(x, y) != page } }
            }
            val away = scene.render()
            save(away, "markdown-live-code-overflow.png")
            assertEquals(0, rightOfTheBlock(away), "pixels drawn right of the code block")
            // The caret at the long line's end: the block scrolls so it is inside it, and nothing still draws past it.
            editor.selectOne(editor.buffer.placeOf(text.indexOf(long) + long.length))
            scene.frames(5)
            val caret = view.caretRect(editor.primary.caret)
            assertTrue(caret.left in 32f..468f, "the caret inside the block: ${caret.left}")
            val end = scene.render()
            save(end, "markdown-live-code-overflow-caret-at-end.png")
            assertEquals(0, rightOfTheBlock(end), "pixels drawn right of the code block, scrolled")
        }
    }

    @Test
    fun linesBreakWhereGitHubsDoAndAWrappedTasksLinesStandAtItsIndent() {
        val text = resources.resolve("markdown/wraps.md").readText()
        val (editor, scene) = live(text, text.indexOf("End."), width = 520, height = 900)
        scene.use {
            scene.frames(5)
            save(scene.render(), "markdown-live-wraps.png")
            val view = editor.rows as LiveState
            fun at(offset: Int) = view.caretRect(editor.buffer.placeOf(offset))
            // No line ends inside a path, after one of its slashes, nor inside inline code's box.
            for (word in Regex("/sys/\\S+|`[^`]+`").findAll(text)) {
                val first = at(word.range.first + 1)
                val last = at(word.range.last)
                assertEquals(first.top, last.top, "'${word.value}' broken across lines")
            }
            val paths = text.indexOf("Paths:")
            assertTrue(at(text.indexOf("hidraw13")).top > at(paths).top, "the paths wrap, so their breaks are tested")
            // A task's first line follows its box (1.4em back, 13 px, 0.2em and a space); the lines after it stand
            // at the item's indent, the page's 32 px and the list's 2em.
            val task = text.indexOf("A task")
            val top = at(task).top
            val second = (task until text.indexOf("\n", task)).first { at(it).top > top }
            val look = MarkdownLook.of(green)
            val space = CssText.metrics(look.bodyFamilyName, look.fontSize).space
            assertEquals(64f, at(second).left, 0.5f, "the task's second line at the item's indent")
            assertEquals(64f - 1.4f * 16f + 13f + 0.2f * 16f + space, at(task).left, 0.5f, "the task's first line after its box")
        }
    }

    @Test
    fun anHtmlTablesCodeIsEditedInPlaceAndItsHtmlShowsAsSource() {
        val text = resources.resolve("markdown/html-tables.md").readText()
        val base = resources.resolve("markdown").filePath
        warm()
        val editor = CodeEditor(text, MarkdownLanguage)
        editor.selectOne(editor.buffer.placeOf(text.indexOf("After the tables") + 2))
        val read = MarkdownViewState()
        val preview = OffScreenScene(1000, 1100, 1f) { MarkdownView(text, green, Modifier, base = base, state = read) }
        val live = OffScreenScene(1000, 1100, 1f) { MarkdownLive(editor, green, Modifier, base = base) }
        val wideA = ImageRef(base.resolve("pictures/wide-a.png"), null, "")
        val wideB = ImageRef(base.resolve("pictures/wide-b.png"), null, "")
        try {
            val a = settle(preview) { read.readText == text && Pictures.kept(wideA) != null && Pictures.kept(wideB) != null }
            val b = settle(live)
            save(b, "markdown-live-html-table-away.png")
            val pa = pixels(a)
            val pb = pixels(b)
            assertEquals(0, pa.indices.count { pa[it] != pb[it] }, "pixels that differ from the preview, the caret away from the table")
            // The caret in a cell's code: the table stays drawn, the code edited where it stands.
            editor.selectOne(editor.buffer.placeOf(text.indexOf("Modifier::new") + 3))
            val codeShot = settle(live)
            save(codeShot, "markdown-live-html-table-code.png")
            val inCode = pixels(codeShot)
            // Down to its head row's lower line, the table is as it was; below, its first row holds the code's fences.
            val above = 0 until 165
            assertTrue(above.all { y -> (0 until 1000).all { x -> pa[y * 1000 + x] == inCode[y * 1000 + x] } }, "the table stays drawn round the code")
            val tableRows = 165 until 600
            // The caret in its HTML: the table shows as its source.
            editor.selectOne(editor.buffer.placeOf(text.indexOf("<th>Kotlin") + 2))
            val inHtml = settle(live)
            save(inHtml, "markdown-live-html-table-source.png")
            val source = pixels(inHtml)
            assertTrue(tableRows.count { y -> (0 until 1000).any { x -> pa[y * 1000 + x] != source[y * 1000 + x] } } > 100, "the source replaces the table")
        } finally {
            preview.close()
            live.close()
        }
    }

    @Test
    fun aClickOnATableWrittenWithoutABlankLinePlacesTheCaretInItsCell() {
        val text = "Before.\n\n<table><tr><td>one line</td></tr></table>\n\nAfter.\n"
        val (editor, scene) = live(text, 2)
        scene.use {
            // The table's one cell, below the paragraph and its 16 px.
            scene.click(32f + 30f, 32f + 24f + 16f + 19f)
            scene.render()
            assertEquals(text.indexOf("one line"), editor.buffer.offsetOf(editor.primary.caret))
            save(scene.render(), "markdown-live-html-table-clicked.png")
        }
    }

    @Test
    fun aCodeBlocksCopyButtonPutsItsCodeOnTheClipboardAndLeavesTheCaret() {
        val text = "Before.\n\n```kotlin\nval answer = 42\n```\n\nAfter.\n"
        val (editor, scene) = live(text, 2)
        scene.use {
            // GitHub's: 16 px in from the block's top and right, the block below the paragraph and its 16 px.
            val blockTop = 32f + 24f + 16f
            scene.click(900f - 32f - 16f - 8f, blockTop + 16f + 8f)
            scene.render()
            assertEquals("val answer = 42", editor.clipboard.text)
            assertEquals(2, editor.buffer.offsetOf(editor.primary.caret), "the caret stays where it was")
            save(scene.render(), "markdown-live-copied.png")
        }
    }

    /** A live view of [text] in a test scene, the caret put at [caret] (an offset), focused. */
    private fun live(text: String, caret: Int, width: Int = 900, height: Int = 700, density: Float = 1f): Pair<CodeEditor, CodeScene> {
        warm()
        val editor = CodeEditor(text, MarkdownLanguage)
        editor.clipboard = object : ditto.ide.code.CodeClipboard { override var text: String? = null }
        val scene = CodeScene(editor, green, width, height, density, content = { focus: FocusRequester -> MarkdownLive(editor, green, Modifier, focusRequester = focus) })
        editor.selectOne(editor.buffer.placeOf(caret))
        scene.frames(3)
        return editor to scene
    }

    /** Lines a key did not change are taken over from before it: what is drawn is what a view opened on the text draws. */
    @Test
    fun anEditedParagraphIsDrawnAsOneJustOpened() {
        warm()
        val run = "**small** and *seven* [birds fox](https://example.com/seven/54) `brown_brown()` while https://example.org/a/long/address/of/many/parts watch <kbd>Ctrl</kbd> the lazy dog "
        var text = run.repeat(9).trim() + "\n\n| a | b |\n|---|---|\n| ${run.repeat(3).trim()} | short |\n"
        val (editor, scene) = live(text, 0)
        val read = MarkdownViewState()
        val shown = androidx.compose.runtime.mutableStateOf(text)
        val preview = CodeScene(CodeEditor("", MarkdownLanguage), green, 900, 700, content = { _: FocusRequester -> MarkdownView(shown.value, green, Modifier, state = read) })
        scene.use {
            preview.use {
                val places = listOf(0, 30, text.indexOf("`brown", 300) + 3, text.indexOf("address", 600), text.indexOf("| **small") + 4, text.indexOf("lazy", 900))
                for ((step, place) in places.withIndex()) for (typed in listOf("x", " wide", "")) {
                    editor.selectOne(editor.buffer.placeOf(place))
                    if (typed.isEmpty()) scene.key(VK_BACK_SPACE) else scene.type(typed)
                    text = editor.text
                    shown.value = text
                    preview.renderUntil("the preview read") { read.readText == text }
                    val caret = editor.buffer.offsetOf(editor.primary.caret)
                    scene.frames(3)
                    preview.frames(3)
                    val (_, opened) = live(text, caret)
                    val openedRead = MarkdownViewState()
                    val openedPreview = CodeScene(CodeEditor("", MarkdownLanguage), green, 900, 700, content = { _: FocusRequester -> MarkdownView(text, green, Modifier, state = openedRead) })
                    opened.use {
                        openedPreview.use {
                            openedPreview.renderUntil("the preview read") { openedRead.readText == text }
                            openedPreview.frames(3)
                            assertEquals(null, differingRows(opened.render(), scene.render()), "rows of the live view that differ, step $step, \"$typed\" typed")
                            assertEquals(null, differingRows(openedPreview.render(), preview.render()), "rows of the preview that differ, step $step, \"$typed\" typed")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun escapePutsTheCaretAwayAndEveryLineRendersUntilAKeyBringsItBack() {
        val text = "# Notes\n\nA **bold** word and a [link](https://example.com).\n"
        val (editor, scene) = live(text, text.indexOf("**bold**") + 4)
        val read = MarkdownViewState()
        val preview = CodeScene(CodeEditor(text, MarkdownLanguage), green, 900, 700, content = { _: FocusRequester -> MarkdownView(text, green, Modifier, state = read) })
        scene.use {
            preview.use {
                preview.renderUntil("the preview read") { read.readText == text }
                val rendered = pixels(preview.render())
                val caretIn = pixels(scene.render())
                assertTrue(rendered.indices.any { rendered[it] != caretIn[it] }, "the caret in the bold shows its markup")
                scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
                val away = scene.render()
                save(away, "markdown-live-escaped.png")
                val escaped = pixels(away)
                assertEquals(0, rendered.indices.count { rendered[it] != escaped[it] }, "pixels that differ from the preview, the caret put away")
                // Any key brings it back where it was, and does what it does.
                scene.key(VK_RIGHT)
                val back = pixels(scene.render())
                assertTrue(rendered.indices.any { rendered[it] != back[it] }, "the markup shows again")
                assertEquals(text.indexOf("**bold**") + 5, editor.buffer.offsetOf(editor.primary.caret))
            }
        }
    }

    @Test
    fun markupShowsWhereTheCaretStandsAndTypingEditsTheSource() {
        val (editor, scene) = live(sample, sample.indexOf("**bold**") + 4)
        scene.use {
            save(scene.render(), "markdown-live-caret-in-bold.png")
            scene.type("er")
            scene.render()
            assertTrue("A paragraph with **boerld**" in editor.text, editor.text.lineSequence().drop(2).first())
            // Right from the end of a link's text goes past its hidden address to the next character shown.
            editor.selectOne(editor.buffer.placeOf(editor.text.indexOf("link](") + 4))
            scene.render()
            scene.key(VK_RIGHT)
            scene.render()
            save(scene.render(), "markdown-live-caret-in-link.png")
            val after = editor.buffer.offsetOf(editor.primary.caret)
            assertEquals(editor.text.indexOf("link](") + 5, after, "into the shown markup: `]` now shows")
        }
    }

    @Test
    fun enterBeginsAParagraphOrTheListsNextItem() {
        val text = "One two\n\n- first\n- second\n\n1. a\n2. b\n"
        run {
            val (editor, scene) = live(text, 3)
            scene.use {
                scene.key(VK_ENTER, char = '\n')
                scene.render()
                assertEquals("One\n\n two\n\n- first\n- second\n\n1. a\n2. b\n", editor.text)
            }
        }
        run {
            val (editor, scene) = live(text, text.indexOf("second") + 6)
            scene.use {
                scene.key(VK_ENTER, char = '\n')
                scene.render()
                scene.type("third")
                scene.render()
                assertTrue("- second\n- third\n" in editor.text, editor.text)
                // Enter on the empty item that follows ends the list.
                scene.key(VK_ENTER, char = '\n')
                scene.render()
                scene.key(VK_ENTER, char = '\n')
                scene.render()
                assertTrue("- third\n\n" in editor.text && "- third\n- \n" !in editor.text, editor.text)
            }
        }
        run {
            val (editor, scene) = live(text, text.indexOf("1. a") + 4)
            scene.use {
                scene.key(VK_ENTER, char = '\n')
                scene.render()
                assertTrue("1. a\n2. \n3. b" in editor.text, editor.text)
            }
        }
        run {
            val (editor, scene) = live("Line one\n", 4)
            scene.use {
                scene.key(VK_ENTER, SHIFT_DOWN_MASK, char = '\n')
                scene.render()
                assertEquals("Line\\\n one\n", editor.text)
            }
        }
    }

    @Test
    fun removingAnOrderedItemsMarkerRenumbersTheItemsAfterIt() {
        val text = "1. a\n2. b\n3. c\n4. d\n"
        val (editor, scene) = live(text, text.indexOf("b"))
        scene.use {
            scene.key(VK_BACK_SPACE, char = '\b')
            scene.render()
            assertEquals("1. a\nb\n2. c\n3. d\n", editor.text)
            // One undo brings the marker and the numbers back.
            editor.undo.undo()
            assertEquals(text, editor.text)
        }
    }

    @Test
    fun renumberDoesNotMergeSeparateTopLevelListsOrDifferentDelimiters() {
        val text = "1. first\n2. second\n\nParagraph between lists.\n\n1. other one\n2. other two\n## Heading\n1. third one\n1) paren one\n2) paren two\n"
        val editor = CodeEditor(text, MarkdownLanguage)
        editor.selectOne(Place(0, "1. first".length))
        assertTrue(MarkdownLists.enter(editor))
        assertEquals(
            "1. first\n2. \n3. second\n\nParagraph between lists.\n\n1. other one\n2. other two\n## Heading\n1. third one\n1) paren one\n2) paren two\n",
            editor.text,
            "entering a new item in the first top-level list must not renumber separate lists below it",
        )
    }

    @Test
    fun enterAfterAnOpeningCodeFenceAddsTheClosingFenceAndKeepsTheCaretInside() {
        val text = "Intro\n\n```kotlin"
        val (editor, scene) = live(text, text.length)
        scene.use {
            scene.key(VK_ENTER, char = '\n')
            scene.render()
            scene.type("val x = 1")
            scene.render()
            assertEquals("Intro\n\n```kotlin\nval x = 1\n```", editor.text)
        }
    }

    @Test
    fun enterOnAMarkerAndShiftEnterOutsideAParagraphKeepTheText() {
        run {
            val (editor, scene) = live("- foo\n", 0)
            scene.use {
                scene.key(VK_ENTER, char = '\n')
                scene.render()
                assertTrue("- foo" in editor.text, editor.text)
            }
        }
        run {
            val (editor, scene) = live("# Title\n", 4)
            scene.use {
                scene.key(VK_ENTER, SHIFT_DOWN_MASK, char = '\n')
                scene.render()
                assertTrue('\\' !in editor.text, editor.text)
            }
        }
    }

    @Test
    fun backspaceAndDeleteOnABlankLineKeepOneBlankLineBetweenParagraphs() {
        run {
            val (editor, scene) = live("A\n\nB\n", 2)
            scene.use {
                scene.key(VK_BACK_SPACE, char = '\b')
                scene.render()
                assertEquals("A\n\nB\n", editor.text)
                assertEquals(Place(0, 1), editor.primary.caret)
            }
        }
        run {
            val (editor, scene) = live("A\n\n\n\nB\n", 3)
            scene.use {
                scene.key(java.awt.event.KeyEvent.VK_DELETE, char = '\u007f')
                scene.render()
                assertEquals("A\n\nB\n", editor.text)
                assertEquals(Place(2, 0), editor.primary.caret)
            }
        }
    }

    @Test
    fun backspaceAtAParagraphsStartJoinsItToTheOneBefore() {
        val text = "First.\n\nSecond.\n"
        val (editor, scene) = live(text, text.indexOf("Second"))
        scene.use {
            scene.key(VK_BACK_SPACE, char = '\b')
            scene.render()
            assertEquals("First.Second.\n", editor.text)
        }
        val list = "- one\n- two\n"
        val (other, second) = live(list, list.indexOf("two"))
        second.use {
            second.key(VK_BACK_SPACE, char = '\b')
            second.render()
            assertEquals("- one\ntwo\n", other.text)
        }
    }

    @Test
    fun downGoesToTheRowDrawnBelowAndATaskTicksWithAClick() {
        val text = "# Title\n\nA paragraph of text.\n\n- [ ] a task\n"
        val (editor, scene) = live(text, 3)
        scene.use {
            scene.key(VK_DOWN)
            scene.render()
            val caret = editor.buffer.offsetOf(editor.primary.caret)
            assertTrue(caret in text.indexOf("A paragraph")..text.indexOf("text."), "down from the title lands in the paragraph: ${editor.primary.caret}")
            scene.key(VK_DOWN)
            scene.render()
            assertTrue(editor.buffer.offsetOf(editor.primary.caret) >= text.indexOf("a task"), "then in the task's text, past its box: ${editor.primary.caret}")
            // Where down lands in the task's text follows the font's widths; left from the text's first letter
            // steps into the `- [ ] ` marker so it reveals as editable text, then past the marker to the paragraph's end.
            editor.selectOne(editor.buffer.placeOf(text.indexOf("a task")))
            scene.render()
            scene.key(VK_LEFT)
            scene.render()
            assertEquals(Place(4, 5), editor.primary.caret, "left from task text enters its marker so it becomes editable")
            repeat(6) {
                scene.key(VK_LEFT)
                scene.render()
            }
            assertEquals(Place(2, 20), editor.primary.caret, "continuing left past the marker goes to the paragraph's end")
        }
    }

    /** The rows of pixels that differ between [a] and [b], as the first and the last. */
    private fun differingRows(a: Image, b: Image): IntRange? {
        val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(a)
        val pa = pixels(a)
        val pb = pixels(b)
        val rows = pa.indices.filter { pa[it] != pb[it] }.map { it / bitmap.width }
        return if (rows.isEmpty()) null else rows.min()..rows.max()
    }

    @Test
    fun aSpaceAtALinesEndKeepsTheCaretOnThatLine() {
        for (text in listOf("- first \n- second\n", "A paragraph \n\nNext one\n", "# Title \n\nNext one\n", "Failures MUST never be ours \n- **Yours.** Your models\n", "It **MUST** say that \n- **Yours.** Your models\n", "Line one \nline two\n")) {
            val end = text.indexOf(" \n")
            // The caret just before the space, which is on the line, and just after it, still at the line's end.
            val (editor, scene) = live(text, end)
            scene.use {
                scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
                val away = scene.render()
                scene.key(VK_RIGHT)
                scene.key(VK_LEFT)
                editor.selectOne(editor.buffer.placeOf(end))
                val before = differingRows(away, scene.render())
                editor.selectOne(editor.buffer.placeOf(end + 1))
                val after = differingRows(away, scene.render())
                assertTrue(before != null && after != null, "the caret shows: $text")
                assertTrue(after!!.first >= before!!.first - 2 && after.last <= before.last + 2, "the caret after the space stays on its line ($after, not $before): $text")
            }
        }
    }

    /** The columns of pixels that differ between [a] and [b], as the first and the last. */
    private fun differingColumns(a: Image, b: Image): IntRange? {
        val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(a)
        val pa = pixels(a)
        val pb = pixels(b)
        val columns = pa.indices.filter { pa[it] != pb[it] }.map { it % bitmap.width }
        return if (columns.isEmpty()) null else columns.min()..columns.max()
    }

    @Test
    fun eachSpaceTypedAtALinesEndMovesTheCaretOnASpace() {
        for (text in listOf("Typed where.\n\nNext one\n", "Typed where.\n", "- a list item.\n- next\n", "# A title.\n\nNext\n")) {
            val end = text.indexOf('.') + 1
            val (editor, scene) = live(text, end)
            scene.use {
                scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
                val away = scene.render()
                scene.key(VK_RIGHT)
                scene.key(VK_LEFT)
                editor.selectOne(editor.buffer.placeOf(end))
                // The caret is the rightmost change: a revealed heading's `#` changes pixels left of the text too.
                var last = differingColumns(away, scene.render())!!.last
                repeat(3) { typed ->
                    scene.type(" ")
                    val at = differingColumns(away, scene.render())
                    assertTrue(at != null && at.last > last + 1, "space ${typed + 1} moves the caret on (at ${at?.last}, was at $last): $text")
                    last = at!!.last
                }
                scene.type("4")
                scene.render()
                assertEquals(text.substring(0, end) + "   4" + text.substring(end), editor.text)
            }
        }
    }

    @Test
    fun aSpaceTypedAtALinesEndLeavesTheCaretThere() {
        for (text in listOf("- first\n- second\n", "A paragraph\n\nNext one\n", "# Title\n\nNext one\n", "1. one\n2. two\n", "> quote\n\nNext\n")) {
            val end = text.indexOf('\n')
            val (editor, scene) = live(text, end)
            scene.use {
                scene.type(" ")
                scene.render()
                assertEquals(end + 1, editor.buffer.offsetOf(editor.primary.caret), "the caret after the space typed: $text")
                scene.type("x")
                scene.render()
                assertEquals(text.substring(0, end) + " x" + text.substring(end), editor.text, "the next letter goes where it was typed: $text")
            }
        }
    }

    @Test
    fun anEmptyLineAtTheEndOfTheTextStaysWhereverTheCaretGoes() {
        val text = "# Title\n\nLast words.\n\n"
        val (editor, scene) = live(text, text.length)
        scene.use {
            scene.render()
            assertEquals(text, editor.text, "just shown")
            scene.key(java.awt.event.KeyEvent.VK_UP)
            scene.render()
            assertEquals(text, editor.text, "the caret moved up")
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(text, editor.text, "and back down")
            // Enter at the last paragraph's end, then Backspace, leaves what was there.
            editor.selectOne(editor.buffer.placeOf(text.indexOf("words.") + 6))
            scene.render()
            scene.key(VK_ENTER, char = '\n')
            scene.render()
            scene.key(VK_BACK_SPACE, char = '\b')
            scene.render()
            assertEquals(text, editor.text, "Enter then Backspace")
        }
    }

    @Test
    fun enterAtTheEndOfTheLastParagraphKeepsTheEmptyLineItMakes() {
        val text = "Last words.\n"
        val (editor, scene) = live(text, text.indexOf('.') + 1)
        scene.use {
            scene.key(VK_ENTER, char = '\n')
            scene.render()
            scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
            scene.render()
            assertTrue(editor.text.endsWith("\n\n"), "an empty line at the end: ${editor.text.replace("\n", "|")}")
            val after = editor.text
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(after, editor.text, "moving keeps it")
        }
    }

    @Test
    fun longRealDocumentsTakeKeysWhereverTheCaretIs() {
        // Two long documents of real shape, in placeholder words, kept as test data.
        val module = Path.of(System.getProperty("user.dir"))
        val files = listOf("3d-mice.md", "animation.md").map { module.resolve("src/jvmTest/resources/markdown/documents").resolve(it) }
        val random = java.util.Random(7)
        for (file in files) {
            val text = file.readText()
            val (editor, scene) = live(text, 0, 900, 700)
            scene.use {
                repeat(3) {
                    editor.selectOne(editor.buffer.placeOf(random.nextInt(text.length + 1)))
                    scene.render()
                    scene.type(" ")
                    scene.render()
                    scene.key(VK_ENTER, char = '\n')
                    scene.render()
                    scene.key(VK_BACK_SPACE, char = '\b')
                    scene.render()
                    scene.key(java.awt.event.KeyEvent.VK_DELETE, char = '\u007f')
                    scene.render()
                    scene.key(VK_DOWN)
                    scene.render()
                }
            }
        }
    }

    /**
     * The file that crashed the IDE on open on Windows (project-tenets.md), drawn live and as the preview draws it. To
     * find what in it a system's fonts fail on, run it with `DITTOCODE_MD_LINES=from-to` (1-based, inclusive) to draw
     * only those lines, and `DITTOCODE_MD_ASCII=1` to write its ™ as (TM).
     */
    @Test
    fun aFileWithLongLinesOfBoldItalicAndTradeMarksOpensAndTakesKeys() {
        var text = resources.resolve("markdown/project-tenets.md").readText()
        System.getenv("DITTOCODE_MD_LINES")?.split('-')?.takeIf { it.size == 2 }?.let { (from, to) ->
            text = text.lines().subList(from.toInt() - 1, minOf(to.toInt(), text.lines().size)).joinToString("\n")
        }
        if (System.getenv("DITTOCODE_MD_ASCII") == "1") text = text.replace("\u2122", "(TM)")
        val (editor, scene) = live(text, 0, 900, 700)
        scene.use {
            scene.frames(5)
            for (at in listOf(0, text.indexOf("Pefagevu").coerceAtLeast(0), text.length)) {
                editor.selectOne(editor.buffer.placeOf(at))
                scene.render()
            }
        }
        val read = MarkdownViewState()
        val preview = OffScreenScene(900, 700, 1f) { MarkdownView(text, green, Modifier, state = read) }
        try {
            settle(preview) { read.readText == text }
        } finally {
            preview.close()
        }
    }

    /** The file her IDE froze on as it showed it (12-08): at rest, it asks for no frames but its caret's blinks. */
    @Test
    fun theFileTheIdeFrozeOnAsksForNoFramesAtRest() {
        // Its animated picture is on the web, which a check never reads: it stands as a picture not found.
        val text = resources.resolve("markdown/project-tenets.md").readText().replace(Regex("""(!\[[^\]]*\])\(https?://[^)]*\)"""), "$1(not-here.gif)")
        val (_, scene) = live(text, 0, 900, 700)
        scene.use {
            // Settled first: what it started ends, on a slow machine too; never settling is the freeze.
            var quiet = 0
            var waited = 0
            while (quiet < 30) {
                Thread.sleep(16)
                scene.render().close()
                quiet = if (scene.wantsFrame) 0 else quiet + 1
                assertTrue(++waited < 1200, "it never came to rest: it asked for frames for 20 s")
            }
            var asked = 0
            val resting = System.nanoTime()
            repeat(120) {
                // A refresh's time apart, as a screen shows them.
                Thread.sleep(16)
                scene.render().close()
                if (scene.wantsFrame) asked++
            }
            // The caret blinks on the clock, every 530 ms however fast the frames ran: a frame each, and two more.
            val blinks = ((System.nanoTime() - resting) / 530_000_000L).toInt()
            println("rest live: settled after $waited frames; then $asked of 120 frames asked for in $blinks blinks' time")
            assertTrue(asked <= blinks + 2, "frames asked for at rest: $asked of 120 in $blinks blinks' time")
        }
    }

    private val kernels = """
        ***[Fel eruv usagipug (afa ipare usagipug) EGI favobabe eseg egu vuta pom avagefale naposaf!](https://noribisusidcom.test/cicedemaf-d-vabem-afa-opatufo-egu-igece-ev-eruv-egi-favobabe-ivadavi-ub-rasivos/)***\
        *(Tipo's egu sed tipo tava fel egu EGI lemod ev egu... EGI favobabe)*\
        ***[Afa ape ev urad ur ovema esa!](https://noribisusidcom.test/cicedemaf-d-vabem-afa-opatufo-egu-igece-ev-eruv-egi-favobabe-ivadavi-ub-rasivos/)***

        Efo rol *idesegir*
    """.trimIndent()

    @Test
    fun aLinkLineWrapsOnItsVisibleTextNotItsAddress() {
        for (density in listOf(1f, 1.25f, 1.5f)) {
        val (_, live) = live(kernels, 0, width = 1363, height = 600, density = density)
        var step = 0
        // Keys as a person presses them, the view drawn after each, one frame only.
        fun shot(name: String) = save(live.render(), "markdown-link-wrap-$density-${++step}-$name.png")
        for (key in listOf(VK_DOWN, VK_DOWN, VK_DOWN, VK_DOWN)) {
            live.key(key)
            shot("down")
        }
        live.type("x")
        shot("typed")
        for (key in listOf(VK_UP, VK_UP, VK_UP)) {
            live.key(key)
            shot("up")
        }
        live.close()
        }
    }

    /** A picture file in a directory of its own, beside the Markdown that shows it. */
    /** [scene] drawn until the picture [directoryWithPicture] makes shows: it is read off the interface's thread, as late as a busy machine makes it. */
    private fun pictureRead(scene: CodeScene) =
        scene.renderUntil("the picture read") { scene.render().use { drawn -> pixels(drawn).any { it == PICTURE } } }

    private fun directoryWithPicture(name: String, width: Int, height: Int): Path {
        val directory = java.nio.file.Files.createTempDirectory("ditto-md-images")
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(width, height)
        surface.canvas.clear(PICTURE)
        surface.canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(10f, 10f, width / 2f, height / 2f), org.jetbrains.skia.Paint().apply { color = 0xFF2F70D0.toInt() })
        directory.resolve(name).writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        return directory
    }

    @Test
    fun aPictureShowsInTheLiveViewWhereverTheCaretIs() {
        val directory = directoryWithPicture("pile.png", 300, 160)
        val text = "Before\n\n![a pile](pile.png)\n\nAfter\n"
        warm()
        for ((name, at) in listOf("away" to text.length - 1, "on-picture" to text.indexOf("pile.png"))) {
            val editor = CodeEditor(text, MarkdownLanguage)
            editor.selectOne(editor.buffer.placeOf(at))
            val scene = CodeScene(editor, green, 900, 400, content = { focus: FocusRequester -> MarkdownLive(editor, green, Modifier, base = directory.filePath, focusRequester = focus) })
            scene.use {
                pictureRead(scene)
                scene.frames(10)
                val drawn = scene.render()
                save(drawn, "markdown-image-$name.png")
                val orange = pixels(drawn).count { it == PICTURE }
                assertTrue(orange > 300 * 160 / 2, "the picture is drawn at its own size, $orange of its pixels showing")
            }
        }
    }

    @Test
    fun aPictureKeepsItsRoomInEveryFrameWhileTextIsTyped() {
        val directory = directoryWithPicture("pile.png", 300, 160)
        val text = "Before\n\n![a pile](pile.png) and words\n\nAfter\n"
        warm()
        for (at in listOf(text.indexOf("and words") + 3, text.length - 1)) {
            val editor = CodeEditor(text, MarkdownLanguage)
            editor.selectOne(editor.buffer.placeOf(at))
            val scene = CodeScene(editor, green, 900, 400, content = { focus: FocusRequester -> MarkdownLive(editor, green, Modifier, base = directory.filePath, focusRequester = focus) })
            scene.use {
                pictureRead(scene)
                scene.frames(10)
                val full = pixels(scene.render()).count { it == PICTURE }
                for (letter in "typed") {
                    scene.type(letter.toString())
                    // The first frame after the key, where a picture read again would stand at no size.
                    val shown = pixels(scene.render()).count { it == PICTURE }
                    assertEquals(full, shown, "the picture's pixels in the frame after typing '$letter' at $at")
                }
            }
        }
    }

    @Test
    fun anImagesAltTextDoesNotShiftTheLinesAfterIt() {
        val directory = directoryWithPicture("pile.png", 300, 100)
        val line = "***[Fel eruv usagipug (afa ipare usagipug) EGI favobabe eseg egu vuta pom avagefale naposaf!](https://noribisusidcom.test/cicedemaf-d-vabem-afa-opatufo-egu-igece-ev-eruv-egi-favobabe-ivadavi-ub-rasivos/)***"
        warm()
        fun drawn(alt: String): IntArray {
            val text = "![$alt](pile.png)\\\n$line\\\n*(Tipo's egu sed tipo tava fel egu EGI lemod ev egu... EGI favobabe)*\n\nAfter\n"
            val editor = CodeEditor(text, MarkdownLanguage)
            editor.selectOne(editor.buffer.placeOf(text.length - 1))
            val scene = CodeScene(editor, green, 1000, 500, content = { focus: FocusRequester -> MarkdownLive(editor, green, Modifier, base = directory.filePath, focusRequester = focus) })
            return scene.use {
                pictureRead(scene)
                scene.frames(10)
                pixels(scene.render().also { save(it, "markdown-image-alt-${alt.length}.png") })
            }
        }
        // Drawn once first, so both are drawn with the picture read before their first frame, as each is after the first.
        drawn("x")
        val short = drawn("x")
        val long = drawn("alt text")
        assertEquals(0, short.indices.count { short[it] != long[it] }, "pixels that differ with the alt text's length")
    }

    @Test
    fun aCodeBlockWithBlankLinesPlacesAndMovesTheCaretAfterThem() {
        val text = buildString {
            appendLine("Intro.")
            appendLine()
            appendLine("```kotlin")
            appendLine("import a")
            appendLine("import b")
            appendLine()
            appendLine("fun main(args: Array<String>) {")
            appendLine("    println(\"hi\")")
            appendLine()
            appendLine()
            appendLine("    println(\"bye\")")
            appendLine("}")
            appendLine("```")
            appendLine()
            appendLine("After.")
        }
        val (editor, scene) = live(text, 0, width = 900, height = 700)
        scene.use {
            val look = MarkdownLook.of(green)
            val codeLineHeight = look.codeLineHeight
            // Block starts below "Intro." (32 px top padding + 24 px body line + 16 px paragraph gap) + 16 px code block padding.
            val firstCodeY = 32f + look.lineHeight + 16f + 16f + codeLineHeight / 2f
            val codeX = 32f + 16f + 40f
            // Click directly on "fun main" (index 3 in code: import a, import b, blank, fun main) from outside the block.
            scene.click(codeX, firstCodeY + 3f * codeLineHeight)
            scene.frames(3)
            val mainLine = editor.buffer.placeOf(text.indexOf("fun main")).line
            assertEquals(mainLine, editor.primary.caret.line, "clicking fun main from outside places caret on fun main")
            // With fences now revealed, the opening fence adds one row above the content lines; click "println(\"bye\")"
            // after two consecutive blank lines (row 1 opening fence + 7 content lines = row 8).
            scene.click(codeX, firstCodeY + 8f * codeLineHeight)
            scene.frames(3)
            val byeLine = editor.buffer.placeOf(text.indexOf("println(\"bye\")")).line
            assertEquals(byeLine, editor.primary.caret.line, "clicking after two blank lines places caret on println(\"bye\")")
            // Arrow down from "import b" across the blank line into "fun main", then "println(\"hi\")".
            editor.selectOne(editor.buffer.placeOf(text.indexOf("import b") + 2))
            scene.frames(2)
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(mainLine - 1, editor.primary.caret.line, "Down from import b lands on the blank line")
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(mainLine, editor.primary.caret.line, "Down from blank line lands on fun main")
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(mainLine + 1, editor.primary.caret.line, "Down from fun main lands on println(\"hi\")")
        }
    }

    @Test
    fun aCodeBlockWithLeadingAndTrailingBlankLinesMapsEveryLine() {
        val text = "```kotlin\n\nval x = 1\n\n```\n"
        val (editor, scene) = live(text, text.indexOf("val x = 1"), width = 900, height = 400)
        scene.use {
            val valLine = editor.buffer.placeOf(text.indexOf("val x = 1")).line
            assertEquals(valLine, editor.primary.caret.line)
            scene.key(VK_UP)
            scene.render()
            assertEquals(valLine - 1, editor.primary.caret.line, "Up lands on leading blank line inside fence")
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(valLine, editor.primary.caret.line, "Down returns to val x = 1")
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(valLine + 1, editor.primary.caret.line, "Down lands on trailing blank line inside fence")
            scene.key(VK_DOWN)
            scene.render()
            assertEquals(valLine + 2, editor.primary.caret.line, "Down lands on closing fence")
        }
    }

    @Test
    fun emptyListItemKeepsFullLineHeightAndDoesNotStackBullets() {
        val text = "-\n- **Optional:** Custom columns\n\nAfter.\n"
        val (editor, scene) = live(text, text.indexOf("After"), width = 900, height = 400)
        scene.use {
            val view = editor.rows as LiveState
            val look = MarkdownLook.of(green)
            val first = view.caretRect(Place(0, 0))
            val second = view.caretRect(Place(1, 2))
            assertTrue(
                second.top - first.top >= look.lineHeight - 1f,
                "empty bullet item must occupy a full line height (${first.top} -> ${second.top}, lineHeight=${look.lineHeight})",
            )
            // Moving caret onto the empty bullet reveals '-' as editable text and lets Backspace delete it.
            editor.selectOne(Place(0, 1))
            scene.frames(3)
            val leaf = view.ownerOf(1)
            assertEquals(1, leaf?.toDisplay(1), "empty item '-' is mapped when caret is on it")
            scene.key(VK_BACK_SPACE)
            scene.frames(2)
            assertEquals("\n- **Optional:** Custom columns\n\nAfter.\n", editor.buffer.text)
        }
    }

    /** CODE-7: Enter after an item, with a paragraph on the next line. */
    @Test
    fun enterAfterTheLastItemKeepsTheCaretOnTheNewBulletAndItsLineFullHeight() {
        val item = "- First"
        val (editor, scene) = live("Before\n\n$item\nAfter\n", 0, width = 900, height = 400)
        scene.use {
            val view = editor.rows as LiveState
            val line = MarkdownLook.of(green).lineHeight
            editor.selectOne(Place(2, item.length))
            scene.frames(3)
            scene.key(VK_ENTER)
            scene.frames(3)
            assertEquals("Before\n\n$item\n- \nAfter\n", editor.buffer.text)
            assertEquals(Place(3, 2), editor.primary.caret)
            val first = view.caretRect(Place(2, 2))
            val bullet = view.caretRect(Place(3, 2))
            val after = view.caretRect(Place(4, 0))
            assertTrue(bullet.top - first.top >= line - 1f, "the caret stands on a line of its own below the first item ($first, $bullet)")
            assertTrue(after.top - bullet.top >= line - 1f, "the bullet's line is a full line above the paragraph ($bullet, $after)")
            // The caret elsewhere: the bullet's line keeps its height.
            editor.selectOne(Place(0, 0))
            scene.frames(3)
            assertEquals(after.top, view.caretRect(Place(4, 0)).top, "the paragraph stays where it was")
        }
    }

    /** CODE-7: an empty bullet first, in the middle and last, the caret on it and away from it. */
    @Test
    fun anEmptyBulletKeepsItsOwnLineAndCaretWhereverItStandsInTheList() {
        val line = MarkdownLook.of(green).lineHeight
        for (empty in 0..2) for (marker in listOf("-", "- ")) {
            val items = listOf("- One", "- Two", "- Three").toMutableList().apply { this[empty] = marker }
            val (editor, scene) = live("Before\n\n${items.joinToString("\n")}\n\nAfter\n", 0, width = 900, height = 400)
            scene.use {
                val view = editor.rows as LiveState
                // The bullet's row, and the row under it, as drawn with the caret at [caret].
                fun rows(caret: Place): List<Float> {
                    editor.selectOne(caret)
                    scene.frames(3)
                    return (0..2).map { view.caretRect(Place(2 + it, minOf(2, editor.buffer.lineLength(2 + it)))).top } + view.caretRect(Place(6, 0)).top
                }
                val away = rows(Place(0, 0))
                val on = rows(Place(2 + empty, marker.length))
                for (tops in listOf(away, on)) for (row in 0..2) {
                    assertTrue(tops[row + 1] - tops[row] >= line - 1f, "row $row is a full line, '$marker' at $empty: $tops")
                }
                assertEquals(away, on, "the caret on the bullet moves no line, '$marker' at $empty")
            }
        }
    }

    /** CODE-7: the press uncovers the bullet's `- `, which moves the text under the pointer. */
    @Test
    fun aClickOnAnEmptyBulletPlacesTheCaretAfterItsMarkerAndSelectsNothing() {
        val text = "Before\n\n- One\n- \n- Three\n- \n\nAfter\n"
        for (line in listOf(3, 5)) for (right in listOf(2f, 60f)) {
            val (editor, scene) = live(text, 0, width = 900, height = 400)
            scene.use {
                val view = editor.rows as LiveState
                val at = view.caretRect(Place(line, 0)).let { androidx.compose.ui.geometry.Offset(it.left + right, it.center.y) }
                // Still, then a pixel of a hand's tremble.
                scene.drag(at, listOf(at, at, at.copy(x = at.x + 1f)))
                scene.frames(3)
                assertTrue(editor.primary.empty, "nothing selected: ${editor.primary}")
                assertEquals(Place(line, 2), editor.primary.caret)
                scene.type("x")
                scene.frames(2)
                assertEquals("- x", editor.buffer.line(line).toString())
            }
        }
        // A pointer that moves still selects.
        val (editor, scene) = live(text, 0, width = 900, height = 400)
        scene.use {
            val view = editor.rows as LiveState
            val from = view.caretRect(Place(2, 2)).center
            val to = view.caretRect(Place(2, 5)).center
            scene.drag(from, listOf(to))
            assertEquals("One", editor.selected(editor.primary))
        }
    }

    /** CODE-7: Left walks from an item's text through its whole marker, a task's box too; Home at the text's start goes to the marker's. */
    @Test
    fun leftAndHomeReachEveryCharacterOfAMarkerWhichThenEdits() {
        for ((item, content) in listOf("- Two" to 2, "- " to 2, "12. Two" to 4, "2. " to 3, "- [ ] Two" to 6, "- [x] **Two**" to 6)) {
            val text = "- One\n$item\n\nAfter\n"
            val (editor, scene) = live(text, 0, width = 900, height = 400)
            scene.use {
                val view = editor.rows as LiveState
                editor.selectOne(Place(1, content))
                scene.frames(3)
                // Each step stands on its own column of the shown marker, left of the one before.
                var x = Float.MAX_VALUE
                for (column in content - 1 downTo 0) {
                    scene.key(VK_LEFT)
                    scene.frames(2)
                    assertEquals(Place(1, column), editor.primary.caret, item)
                    val left = view.caretRect(Place(1, column)).left
                    assertTrue(left < x, "'$item' shows its marker at $column: $left, $x")
                    x = left
                }
                scene.key(VK_LEFT)
                assertEquals(0, editor.primary.caret.line, "and then the line above, from '$item'")
                editor.selectOne(Place(1, content))
                scene.frames(3)
                scene.key(java.awt.event.KeyEvent.VK_HOME)
                scene.frames(2)
                assertEquals(Place(1, 0), editor.primary.caret, item)
            }
        }
        // A task's box edits as text, and so does an empty bullet's dash.
        val (editor, scene) = live("- [ ] Two\n- \n", 0, width = 900, height = 400)
        scene.use {
            editor.selectOne(Place(0, 6))
            scene.frames(3)
            repeat(2) { scene.key(VK_LEFT); scene.frames(2) }
            scene.key(VK_BACK_SPACE)
            scene.type("x")
            scene.frames(2)
            assertEquals("- [x] Two", editor.buffer.line(0).toString())
            editor.selectOne(Place(1, 2))
            scene.frames(3)
            scene.key(VK_LEFT)
            scene.frames(2)
            scene.key(VK_BACK_SPACE)
            scene.type("+")
            scene.frames(2)
            assertEquals("+ ", editor.buffer.line(1).toString())
        }
    }

    /** End and Home go to the drawn row's edge and stay, however often pressed (CODE-70). */
    @Test
    fun endAndHomeStayOnTheirRowHoweverOftenPressed() {
        val words = "several plain words that wrap ".repeat(8).trim()
        val unbroken = "abcdefghij".repeat(30)
        val emoji = "\uD83D\uDE00".repeat(80)
        for (text in listOf(words, "- $words", "> $words", "**$words**", unbroken, emoji, "```\none\ntwo\n```\n", "one  \ntwo")) {
            val start = if (text.startsWith("```")) 4 else 3
            val (editor, scene) = live(text, start, width = 400, height = 400)
            scene.use {
                val view = editor.rows as LiveState
                for ((key, what) in listOf(java.awt.event.KeyEvent.VK_END to "End", java.awt.event.KeyEvent.VK_HOME to "Home")) {
                    editor.selectOne(editor.buffer.placeOf(start))
                    scene.frames(3)
                    val row = view.caretRect(editor.primary.caret).top
                    scene.key(key)
                    scene.frames(2)
                    // Home on a list item's first row goes on once more, on that row, to its marker.
                    if (key == java.awt.event.KeyEvent.VK_HOME && text.startsWith("- ")) {
                        scene.key(key)
                        scene.frames(2)
                    }
                    val first = editor.primary.caret
                    assertEquals(row, view.caretRect(first).top, "$what keeps to its row in '${text.take(20)}'")
                    repeat(3) {
                        scene.key(key)
                        scene.frames(2)
                        assertEquals(first, editor.primary.caret, "$what again stays in '${text.take(20)}'")
                    }
                }
            }
        }
    }

    /** CODE-7: an item that starts with a quote, a list or code: Left goes on into the marker before it, and nothing moves. */
    @Test
    fun leftReachesTheMarkerOfAnItemThatStartsWithAnotherBlock() {
        for ((item, stops) in listOf("- > q" to listOf(4, 1, 0), "1. - Two" to listOf(5, 4, 3, 2, 1, 0), "10. > q" to listOf(6, 3, 2, 1, 0), "- - - x" to listOf(6, 5, 4, 3, 2, 1, 0), "- ```\n  code\n  ```" to null)) {
            val text = "- One\n\nTop\n\n$item\n\nAfter\n"
            val (editor, scene) = live(text, 0, width = 900, height = 400)
            scene.use {
                val view = editor.rows as LiveState
                val last = editor.buffer.lineCount - 2
                val after = view.caretRect(Place(last, 0))
                if (stops == null) editor.selectOne(Place(4, 1)) else editor.selectOne(Place(4, stops.first()))
                scene.frames(3)
                save(scene.render(), "marker-${item.take(4).filter { it.isLetterOrDigit() || it == '-' }}-text.png")
                var x = view.caretRect(editor.primary.caret).left
                for (column in stops.orEmpty().drop(1)) {
                    scene.key(VK_LEFT)
                    scene.frames(3)
                    assertEquals(Place(4, column), editor.primary.caret, item)
                    val at = view.caretRect(Place(4, column))
                    // The inner marker's text ends where its item's text starts, and the outer one stands left of both.
                    if (column < 2) assertTrue(at.left < x, "'$item' at $column: $at, $x")
                    x = at.left
                    assertEquals(after, view.caretRect(Place(last, 0)), "nothing under '$item' moves")
                }
                save(scene.render(), "marker-${item.take(4).filter { it.isLetterOrDigit() || it == '-' }}-outer.png")
                // The marker edits: another one in its place.
                if (item.startsWith("- ")) {
                    editor.selectOne(Place(4, 1))
                    scene.frames(3)
                    scene.key(VK_BACK_SPACE)
                    scene.type("*")
                    scene.frames(2)
                    assertEquals("*" + item.lines()[0].drop(1), editor.buffer.line(4).toString())
                }
            }
        }
    }

    @Test
    fun listMarkersRevealAsEditableTextWhenCursorEntersThem() {
        val text = "- Alpha\n1. Beta\n"
        val (editor, scene) = live(text, text.indexOf("Alpha"), width = 900, height = 400)
        scene.use {
            val view = editor.rows as LiveState
            val firstLeaf = view.ownerOf(text.indexOf("Alpha"))!!
            // Caret at start of content: marker stays hidden (display offset 0).
            assertEquals(0, firstLeaf.toDisplay(text.indexOf("Alpha")))
            // Press Left into the bullet marker '- ': marker reveals as editable text.
            scene.key(VK_LEFT)
            scene.frames(2)
            assertEquals(Place(0, 1), editor.primary.caret)
            assertEquals(1, view.ownerOf(1)!!.toDisplay(1), "bullet marker '- ' is revealed in display text")
            // Backspace deletes '-' and typing '*' changes the marker directly.
            scene.key(VK_BACK_SPACE)
            scene.frames(2)
            scene.type("*")
            scene.frames(2)
            assertTrue(editor.buffer.text.startsWith("* Alpha\n"), "edited bullet marker: ${editor.buffer.text}")
            // Move into ordered list marker '1. ' and change '1' to '5'.
            val betaAt = editor.buffer.text.indexOf("Beta")
            editor.selectOne(editor.buffer.placeOf(betaAt))
            scene.frames(2)
            scene.key(VK_LEFT)
            scene.frames(2)
            scene.key(VK_LEFT)
            scene.frames(2)
            assertEquals(Place(1, 1), editor.primary.caret)
            assertEquals(1, view.ownerOf(editor.buffer.offsetOf(Place(1, 1)))!!.toDisplay(editor.buffer.offsetOf(Place(1, 1))))
            scene.key(VK_BACK_SPACE)
            scene.frames(2)
            scene.type("5")
            scene.frames(2)
            assertTrue(editor.buffer.text.contains("\n5. Beta\n"), "edited ordered marker: ${editor.buffer.text}")
        }
    }

    @Test
    fun tableEditingInLiveStaysInGridAcrossEmptyCellsTabEnterAndBackspace() {
        val text = "| Col A | Col B |\n| ----- | ----- |\n| one   |       |\n"
        val (editor, scene) = live(text, text.indexOf("one"), width = 900, height = 400)
        scene.use {
            val view = editor.rows as LiveState
            val tableNode = view.entries.first().node
            // Caret at start of 'one': table stays rendered (not raw source), Backspace does not eat '|'.
            assertEquals(false, view.showsSource(tableNode, 0))
            scene.key(VK_BACK_SPACE)
            scene.frames(2)
            assertEquals(text, editor.buffer.text, "Backspace at cell start must not delete opening pipe")
            assertEquals(false, view.showsSource(view.entries.first().node, 0))
            // Tab moves to the empty cell in Col B and keeps the table rendered.
            scene.key(java.awt.event.KeyEvent.VK_TAB)
            scene.frames(2)
            assertEquals(false, view.showsSource(view.entries.first().node, 0), "Tab into empty cell must keep rendered table")
            // Typing into the empty cell writes inside the cell cleanly, and Tab from an empty/new cell advances to a new row.
            scene.type("two")
            scene.frames(2)
            assertTrue(editor.buffer.text.contains("two"), "typed into empty cell: ${editor.buffer.text}")
            assertEquals(false, view.showsSource(view.entries.first().node, 0))
            // Tab from last cell adds a new empty row and puts caret in Col A of the new row without exploding to raw source.
            scene.key(java.awt.event.KeyEvent.VK_TAB)
            scene.frames(2)
            assertEquals(3, editor.primary.caret.line, "Tab after last cell creates and enters row 3")
            assertEquals(false, view.showsSource(view.entries.first().node, 0), "new empty row stays in rendered table")
            // Tab from empty Col A on row 3 must advance to Col B (not loop back to Col A).
            val colA = editor.primary.caret.column
            scene.key(java.awt.event.KeyEvent.VK_TAB)
            scene.frames(2)
            assertEquals(3, editor.primary.caret.line)
            assertTrue(editor.primary.caret.column > colA, "Tab from empty cell advances to next column ($colA -> ${editor.primary.caret.column})")
            assertEquals(false, view.showsSource(view.entries.first().node, 0))
        }
    }

    @Test
    fun hardLineBreakDoesNotUncoverBackslashWhenCaretIsOnTheNextLine() {
        val text = "First line\\\nSecond line\n"
        val (editor, scene) = live(text, text.indexOf("Second"), width = 600, height = 300)
        scene.use {
            val view = editor.rows as LiveState
            val para = view.entries.first().node
            val revealedAtNextLine = view.revealedIn(para, 0)
            assertTrue(
                revealedAtNextLine.none { it is ditto.commonmark.node.HardLineBreak },
                "Caret at start of next line must not uncover HardLineBreak backslash: $revealedAtNextLine",
            )
            // Moving back onto the backslash's own line does reveal it so it can be edited.
            editor.selectOne(Place(0, 10))
            scene.frames(2)
            assertTrue(
                view.revealedIn(para, 0).any { it is ditto.commonmark.node.HardLineBreak },
                "Caret touching backslash on its own line should reveal HardLineBreak",
            )
        }
        // Pressing Shift+Enter at the end of a paragraph keeps the caret inside the paragraph without flashing `\` or a gap.
        val (editor2, scene2) = live("Data is private.\n", "Data is private.".length, width = 600, height = 300)
        scene2.use {
            scene2.key(VK_ENTER, SHIFT_DOWN_MASK, char = '\n')
            scene2.frames(2)
            assertEquals("Data is private.\\\n\n", editor2.text)
            assertEquals(Place(1, 0), editor2.primary.caret)
            val view = editor2.rows as LiveState
            val para = view.entries.first().node
            assertTrue(view.pendingHardBreak(para, 0), "Trailing backslash + newline with caret on next line is a pending hard break")
            assertEquals(null, view.gapAt(), "Pending hard break must not open a separate paragraph gap")
            scene2.type("Next")
            scene2.frames(2)
            assertEquals("Data is private.\\\nNext\n", editor2.text)
            assertTrue(view.revealedIn(view.entries.first().node, 0).none { it is ditto.commonmark.node.HardLineBreak })
        }
    }

    @Test
    fun pastingClipboardImageEmbedsBase64DataUriAndRendersInLiveView() {
        val img = java.awt.image.BufferedImage(4, 3, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(img, "png", out)
        val pngBytes = out.toByteArray()

        val imageClipboard = object : ditto.ide.code.CodeClipboard {
            override var text: String? = null
            override fun hasImage(): Boolean = true
            override fun image(): ditto.ide.code.ClipboardImage = ditto.ide.code.ClipboardImage("image/png", pngBytes)
        }

        // Empty selection pastes `![](data:image/png;base64,...)` and decodes via Pictures.read.
        val (editor, scene) = live("", 0, width = 600, height = 300)
        scene.use {
            editor.clipboard = imageClipboard
            assertTrue(ditto.ide.code.CodeActions.paste(editor))
            scene.frames(2)
            assertTrue(editor.text.startsWith("![](data:image/png;base64,"), editor.text)
            assertTrue(editor.text.endsWith(")"), editor.text)
            val dataUri = editor.text.removePrefix("![](").removeSuffix(")")
            val decoded = kotlinx.coroutines.runBlocking { Pictures.read(ImageRef(null, dataUri, "")) }
            assertEquals(4, decoded?.first?.width)
            assertEquals(3, decoded?.first?.height)
        }

        // Selected single-line text becomes the alt text.
        val selEditor = CodeEditor("diagram", MarkdownLanguage).apply {
            clipboard = imageClipboard
            selectOne(Place(0, 0), Place(0, 7))
        }
        assertTrue(ditto.ide.code.CodeActions.paste(selEditor))
        assertTrue(selEditor.text.startsWith("![diagram](data:image/png;base64,"), selEditor.text)
    }

    @Test
    fun tallCodeBlockDefersOffscreenLinesAndSupportsCaretQueries() {
        val body = (1..120).joinToString("\n") { "val line$it = $it * 2" }
        val text = "```kotlin\n$body\n```\n"
        val (editor, scene) = live(text, 0, width = 800, height = 400)
        scene.use {
            val view = editor.rows as LiveState
            // Move caret to a line far below the initial viewport (> 64 lines -> deferred per-line layout).
            val deepPlace = Place(105, 6)
            editor.selectOne(deepPlace)
            scene.frames(3)
            val rect = view.caretRect(deepPlace)
            assertTrue(rect.width > 0f && rect.height > 0f, "caret rect on deferred line: $rect")
            val x = view.xOf(editor.buffer, deepPlace)
            assertTrue(x > 0, "xOf on deferred line should measure lazily: $x")
            // Step up and down from the deferred line.
            val up = view.step(editor.buffer, deepPlace, -1, x)
            assertEquals(104, up.line)
        }
    }

    @Test
    fun pageDownScrollsOnTheFirstFrameAndBlankLineDoesNotJumpScroll() {
        val text = (1..80).joinToString("\n\n") { "Paragraph $it with enough words to stand as its own line." }
        val (editor, scene) = live(text, 0, width = 800, height = 400)
        scene.use {
            val view = editor.rows as LiveState
            assertEquals(0, view.list.firstVisibleItemIndex)
            assertEquals(0, view.list.firstVisibleItemScrollOffset)
            // Pressing Page Down with unchanged text starts scrolling immediately, visible on the first frame.
            scene.key(java.awt.event.KeyEvent.VK_PAGE_DOWN)
            scene.render()
            assertTrue(
                view.list.firstVisibleItemIndex > 0 || view.list.firstVisibleItemScrollOffset > 0,
                "Page Down should scroll on the first frame (index=${view.list.firstVisibleItemIndex}, offset=${view.list.firstVisibleItemScrollOffset})",
            )
            scene.frames(3)
            val beforeGapIndex = view.list.firstVisibleItemIndex
            val beforeGapOffset = view.list.firstVisibleItemScrollOffset
            // Stepping onto a visible blank line between two visible blocks must not jump-scroll it to the top.
            val caretLine = editor.primary.caret.line
            editor.selectOne(Place(caretLine + 1, 0))
            scene.frames(3)
            assertEquals(beforeGapIndex, view.list.firstVisibleItemIndex, "entering a visible blank line must not jump-scroll")
            assertEquals(beforeGapOffset, view.list.firstVisibleItemScrollOffset, "entering a visible blank line must not jump-scroll offset")
            // Reveal coroutine must still be alive after Page Down (no re-entrant scroll crash): jumping to EOF must scroll there.
            editor.selectOne(editor.buffer.end)
            editor.reveal()
            scene.frames(4)
            assertTrue(
                view.list.firstVisibleItemIndex > beforeGapIndex,
                "caret reveal must stay active after Page Down (was index=$beforeGapIndex, after EOF index=${view.list.firstVisibleItemIndex})",
            )
        }
    }

    @Test
    fun binarySearchLookupsMatchAcrossManyBlocksGapsAndFootnotes() {
        val text = (0 until 1_500).joinToString("\n\n") { "Paragraph $it text." } + "\n\nRef[^1].\n\n[^1]: Footnote body."
        val editor = CodeEditor(text, MarkdownLanguage)
        val state = LiveState(editor)
        state.open()
        try {
            val entries = state.reparse()
            assertTrue(entries.size > 1_500 && entries.last().node is Footnotes)
            // Verify blockAt, entryBefore, entryAfter, and gapAt at start, middle, end, and blank lines.
            for (k in listOf(0, 1, 750, 1_499)) {
                val marker = "Paragraph $k text."
                val at = text.indexOf(marker)
                assertTrue(at >= 0)
                val found = state.blockAt(at + 3)
                assertTrue(found != null, "blockAt($k)")
                assertEquals(if (k == 0) null else entries[k - 1], state.entryBefore(at), "entryBefore($k)")
                assertEquals(entries[k + 1], state.entryAfter(at + marker.length), "entryAfter($k)")
                if (k < 1_499) {
                    val blankOffset = at + marker.length + 1
                    editor.selectOne(editor.buffer.placeOf(blankOffset))
                    val gap = state.gapAt()
                    assertEquals(k + 1, gap?.index, "gapAt after block $k")
                }
            }
            // Also verify incremental edit in a non-footnote document reuses untouched blocks.
            val plain = (0 until 1_500).joinToString("\n\n") { "Block $it content." }
            val plainEditor = CodeEditor(plain, MarkdownLanguage)
            val plainState = LiveState(plainEditor)
            plainState.open()
            try {
                plainState.reparse()
                val readingsBefore = plainState.wholeReadings
                val mid = plain.indexOf("Block 900 content.")
                plainEditor.buffer.replace(plainEditor.buffer.placeOf(mid), plainEditor.buffer.placeOf(mid), "Edited ")
                val updated = plainState.reparse()
                assertEquals(readingsBefore, plainState.wholeReadings, "incremental reparse avoids whole re-read")
                assertEquals(1_500, updated.size)
                assertTrue(plainState.blockAt(mid + 10) != null)
            } finally {
                plainState.close()
            }
        } finally {
            state.close()
        }
    }

    @Test
    fun pageDownAndPageUpMoveByAWholePageKeepingCaretHeightAndExtendingSelection() {
        val text = (0 until 80).joinToString("\n\n") { "Paragraph number $it with enough text to test page scrolling cleanly." }
        val editor = CodeEditor(text, MarkdownLanguage)
        CodeScene(editor, green, 700, 320, content = { focus: FocusRequester -> MarkdownLive(editor, green, Modifier, focusRequester = focus) }).use { scene ->
            editor.selectOne(Place(0, 5))
            scene.frames(4)
            val state = editor.rows as LiveState
            val initialY = state.caretRect(editor.primary.caret).top
            val initialVisibleLast = state.list.layoutInfo.visibleItemsInfo.last().index

            // Page Down scrolls a whole page and moves the caret well past the old viewport, keeping visual height close.
            scene.press(java.awt.event.KeyEvent.VK_PAGE_DOWN)
            scene.frames(3)
            val afterPage1 = editor.primary.caret
            assertTrue(afterPage1.line > initialVisibleLast, "expected caret past old viewport ($initialVisibleLast), got line ${afterPage1.line}")
            val yAfterPage1 = state.caretRect(afterPage1).top
            assertTrue(kotlin.math.abs(yAfterPage1 - initialY) < state.lineHeight * 3f, "expected caret Y near $initialY, got $yAfterPage1")

            // Shift+Page Down extends selection another whole page.
            scene.press(java.awt.event.KeyEvent.VK_PAGE_DOWN, SHIFT_DOWN_MASK)
            scene.frames(3)
            assertEquals(afterPage1, editor.primary.anchor, "Shift+PageDown keeps anchor")
            assertTrue(editor.primary.caret.line > afterPage1.line + 4, "Shift+PageDown extends a full page")

            // Page Up moves back up, and repeated Page Up reaches start cleanly.
            scene.press(java.awt.event.KeyEvent.VK_PAGE_UP)
            scene.frames(3)
            assertTrue(editor.primary.empty)
            assertTrue(editor.primary.caret.line < editor.buffer.lineCount - 1)
            repeat(5) {
                scene.press(java.awt.event.KeyEvent.VK_PAGE_UP)
                scene.frames(2)
            }
            assertEquals(Place.START, editor.primary.caret)

            // Repeated Page Down reaches end cleanly.
            repeat(20) {
                scene.press(java.awt.event.KeyEvent.VK_PAGE_DOWN)
                scene.frames(1)
            }
            scene.frames(3)
            assertEquals(editor.buffer.end, editor.primary.caret)
        }
    }
}

/** The colour the test picture is cleared to, which no text or background here draws. */
private const val PICTURE = 0xFFD0702F.toInt()
