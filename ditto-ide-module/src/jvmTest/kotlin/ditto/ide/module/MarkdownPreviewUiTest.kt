package ditto.ide.module

import toolkit.appshell.keys.of
import ditto.ide.markdown.MARKDOWN_KEYS
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.v2.runComposeUiTest
import toolkit.ui.EditorTheme
import java.nio.file.Files
import kotlin.io.path.writeText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.input.key.Key
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A Markdown file in the code editor: Live first, then at a click its rendering, its source, and Live again. */
@OptIn(ExperimentalTestApi::class)
class MarkdownPreviewUiTest {
    private val scratch = Files.createTempDirectory("ditto-markdown-preview")
    init {
        scratch.resolve("notes.md").writeText("# Notes heading\n\nSome **bold** text.\n\n- [x] done\n- [ ] to do\n")
    }
    private val host = DirectoryHost(scratch)

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.toFile().deleteRecursively()
    }

    @Test
    fun aMarkdownFileOpensLiveAndSwitchesToPreviewAndSource() = runComposeUiTest {
        val tab = host.opened("notes.md")
        val document = tab.document
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        // Live (WYSIWYG) first: rendered text, the paragraph's markup hidden while the caret is elsewhere.
        assertEquals(MarkdownMode.LIVE, document.markdownMode)
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Some bold text.").fetchSemanticsNodes().isNotEmpty() }

        // Pressed by its click action: a pointer would rest on it and open its tip, a window, which tests have none of.
        onNodeWithText("Preview").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Notes heading").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(MarkdownMode.PREVIEW, document.markdownMode)
        onNodeWithText("Some bold text.").assertExists()

        // The source, editable.
        onNodeWithText("Source").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        onNode(hasSetTextAction()).assertExists()
        assertEquals(MarkdownMode.SOURCE, document.markdownMode)
        assertTrue(onAllNodesWithText("Notes heading").fetchSemanticsNodes().isEmpty(), "the source shows the heading with its #")

        onNodeWithText("Live").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(MarkdownMode.LIVE, document.markdownMode)
    }

    @Test
    fun aMarkdownTabsFormattingKeysAreItsActionsAndCanBeRebound() {
        val tab = host.opened("notes.md")
        val ids = tab.keyActions.map { it.id }
        assertTrue(listOf("bold", "italic", "link", "heading-1", "task", "strikethrough", "code", "paragraph").all { it in ids }, "the formatting actions: $ids")
        val bold = tab.keyActions.first { it.id == "bold" && it.context == MARKDOWN_KEYS }
        val ctrlB = java.awt.event.KeyEvent(object : java.awt.Component() {}, java.awt.event.KeyEvent.KEY_PRESSED, 0L, ditto.ide.code.COMMAND_MASK, java.awt.event.KeyEvent.VK_B, 'b')
        assertTrue(host.documents.documentContext.runs(bold, toolkit.appshell.keys.KeyChord.of(ctrlB)!!), "Ctrl+B is bold until the person chooses another key")
        // On the selection, as one undo step.
        val editor = tab.document.editor
        val at = editor.text.indexOf("Some") 
        editor.selectOne(editor.buffer.placeOf(at), editor.buffer.placeOf(at + 4))
        assertTrue(bold.enabled())
        bold.run()
        assertTrue("**Some** **bold**" in editor.text, editor.text)
        // Chosen another key, the old one no longer runs it.
        host.documents.settings.keymap.assign(bold, toolkit.appshell.keys.KeyChord(java.awt.event.KeyEvent.VK_J, control = true), tab.keyActions)
        assertFalse(host.documents.documentContext.runs(bold, toolkit.appshell.keys.KeyChord.of(ctrlB)!!))
        // A tab of another kind of text has none.
        scratch.resolve("data.txt").writeText("x")
        val other = host.opened("data.txt")
        assertTrue(other.keyActions.none { it.context == MARKDOWN_KEYS }, "plain text has no Markdown keys")
    }

    @Test
    fun selectedTextBringsUpABarOfFormattingButtonsInLiveAndSource() = runComposeUiTest {
        val tab = host.opened("notes.md")
        val editor = tab.document.editor
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Some bold text.").fetchSemanticsNodes().isNotEmpty() }
        val bar = androidx.compose.ui.test.hasTestTag("selection bar")
        onAllNodes(bar).assertCountEquals(0)
        for (mode in listOf(MarkdownMode.LIVE, MarkdownMode.SOURCE)) {
            tab.document.markdownMode = mode
            waitForIdle()
            val at = editor.text.indexOf("Some")
            editor.selectOne(editor.buffer.placeOf(at), editor.buffer.placeOf(at + 4))
            waitUntil(timeoutMillis = 10_000) { onAllNodes(bar).fetchSemanticsNodes().isNotEmpty() }
            System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
                java.io.File(directory).mkdirs()
                javax.imageio.ImageIO.write(onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "markdown-selection-bar-$mode.png"))
            }
            // Each button runs its action, its tooltip naming its keys.
            onNodeWithContentDescription("Bold").performClick()
            waitForIdle()
            assertTrue("**Some**" in editor.text, "$mode: ${editor.text}")
            onNodeWithContentDescription("Bold").performClick()
            waitForIdle()
            assertTrue("**Some**" !in editor.text, "$mode: the second press takes it off")
            // Underline, and the two menus: text size and list.
            editor.selectOne(editor.buffer.placeOf(at), editor.buffer.placeOf(at + 4))
            waitForIdle()
            onNodeWithContentDescription("Underline").performClick()
            waitForIdle()
            assertTrue("<u>Some</u>" in editor.text, "$mode: ${editor.text}")
            onNodeWithContentDescription("Underline").performClick()
            waitForIdle()
            editor.selectOne(editor.buffer.placeOf(at), editor.buffer.placeOf(at + 4))
            waitForIdle()
            onNodeWithContentDescription("Text size").performClick()
            waitForIdle()
            System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
                javax.imageio.ImageIO.write(onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "markdown-selection-bar-size-menu-$mode.png"))
            }
            // With one menu open, one press on the next button's opens that one, and one more goes back.
            onNodeWithContentDescription("List").performMouseInput { click() }
            waitForIdle()
            onNodeWithText("Heading 2").assertDoesNotExist()
            onNodeWithText("Quote").assertExists()
            onNodeWithContentDescription("Text size").performMouseInput { click() }
            waitForIdle()
            onNodeWithText("Heading 2").performClick()
            waitForIdle()
            assertTrue(editor.buffer.line(editor.buffer.placeOf(at).line).startsWith("## "), "$mode: the text size menu makes a heading")
            editor.selectOne(editor.buffer.placeOf(at + 3), editor.buffer.placeOf(at + 7))
            waitForIdle()
            onNodeWithContentDescription("Text size").performClick()
            waitForIdle()
            onNodeWithText("Paragraph").performClick()
            waitForIdle()
            assertTrue(!editor.text.contains("## "), "$mode: and Paragraph takes it off")
            val after = editor.text.indexOf("Some")
            editor.selectOne(editor.buffer.placeOf(after), editor.buffer.placeOf(after + 4))
            waitForIdle()
            onNodeWithContentDescription("Emoji").performClick()
            waitForIdle()
            System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
                javax.imageio.ImageIO.write(onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "markdown-selection-bar-emoji-$mode.png"))
            }
            onNode(androidx.compose.ui.test.hasTestTag("emoji \uD83D\uDE00")).performClick()
            waitForIdle()
            assertTrue("Some\uD83D\uDE00" in editor.text, "$mode: the emoji goes after the selection")
            // Nothing selected, no bar.
            editor.selectOne(editor.buffer.placeOf(at))
            waitForIdle()
            onAllNodes(bar).assertCountEquals(0)
        }
    }

    /** The keys of the formatting actions, pressed as the person presses them, and what each does to "Some" selected. */
    @Test
    fun everyFormattingKeyOfTheBarAndOfTheTabRunsItsActionInLiveAndSource() = runComposeUiTest {
        val tab = host.opened("notes.md")
        val document = tab.document
        val editor = document.editor
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Some bold text.").fetchSemanticsNodes().isNotEmpty() }
        val original = editor.text
        val ctrl = listOf(ditto.ide.code.COMMAND_KEY)
        val ctrlShift = listOf(ditto.ide.code.COMMAND_KEY, Key.ShiftLeft)
        val alt = listOf(Key.AltLeft)
        // Held modifiers, the key, and what "Some" comes to.
        val cases = listOf(
            Triple(ctrl to Key.B, "Ctrl+B", "**Some**"),
            Triple(ctrl to Key.I, "Ctrl+I", "*Some*"),
            Triple(ctrl to Key.U, "Ctrl+U", "<u>Some</u>"),
            Triple(ctrlShift to Key.S, "Ctrl+Shift+S", "~~Some~~"),
            Triple(ctrl to Key.Grave, "Ctrl+`", "`Some`"),
            Triple(ctrlShift to Key.K, "Ctrl+Shift+K", "[Some](url)"),
            Triple(alt to Key.B, "Alt+B", "**Some**"),
            Triple(alt to Key.I, "Alt+I", "*Some*"),
            Triple(alt to Key.U, "Alt+U", "<u>Some</u>"),
            Triple(alt to Key.S, "Alt+S", "~~Some~~"),
            Triple(alt to Key.C, "Alt+C", "`Some`"),
            Triple(alt to Key.K, "Alt+K", "[Some](url)"),
            Triple(alt to Key.Q, "Alt+Q", "> Some **bold**"),
            Triple(alt to Key.Minus, "Alt+-", "- Some **bold**"),
            Triple(alt to Key.One, "Alt+1", "1. Some **bold**"),
            Triple(alt to Key.X, "Alt+X", "- [ ] Some **bold**"),
        )
        for (mode in listOf(MarkdownMode.LIVE, MarkdownMode.SOURCE)) {
            document.markdownMode = mode
            waitForIdle()
            // The text has the keyboard, as it has where the person clicked in it.
            if (mode == MarkdownMode.LIVE) onNodeWithText("Some bold text.").performClick() else onNode(hasSetTextAction()).performClick()
            waitForIdle()
            for ((chord, name, expected) in cases) {
                editor.setText(original, ditto.ide.code.EditKind.OTHER)
                val at = editor.text.indexOf("Some")
                editor.selectOne(editor.buffer.placeOf(at), editor.buffer.placeOf(at + 4))
                waitForIdle()
                val (held, key) = chord
                onRoot().performKeyInput {
                    for (k in held) keyDown(k)
                    pressKey(key)
                    for (k in held.reversed()) keyUp(k)
                }
                waitForIdle()
                assertTrue(expected in editor.text, "$mode $name: ${editor.text}")
            }
            // Alt held shows each button's key at its icon's corner, and letting go takes them away.
            editor.setText(original, ditto.ide.code.EditKind.OTHER)
            val at = editor.text.indexOf("Some")
            editor.selectOne(editor.buffer.placeOf(at), editor.buffer.placeOf(at + 4))
            waitForIdle()
            onRoot().performKeyInput { keyDown(Key.AltLeft) }
            waitForIdle()
            assertTrue(document.bar.altHeld, "$mode: Alt held")
            for (letter in listOf("E", "H", "B", "I", "U", "S", "C", "L", "K")) {
                assertTrue(onAllNodesWithText(letter).fetchSemanticsNodes().isNotEmpty(), "$mode: the key $letter shows on its button")
            }
            System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
                javax.imageio.ImageIO.write(onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "markdown-selection-bar-alt-$mode.png"))
            }
            onRoot().performKeyInput { keyUp(Key.AltLeft) }
            waitForIdle()
            assertFalse(document.bar.altHeld, "$mode: Alt let go")
            // The menus open from their keys.
            for ((key, shows) in listOf(Key.E to "emoji", Key.H to "Heading 2", Key.L to "Bulleted list")) {
                onRoot().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(key) } }
                waitForIdle()
                val open = if (shows == "emoji") onAllNodes(androidx.compose.ui.test.hasTestTag("emoji \uD83D\uDE00")) else onAllNodesWithText(shows)
                assertTrue(open.fetchSemanticsNodes().isNotEmpty(), "$mode Alt+$key opens its menu")
                document.bar.menu = null
                waitForIdle()
            }
        }
    }

    @Test
    fun misspelledWordsAreUnderlinedInLiveAndSourceAndNotInCode() = runComposeUiTest {
        scratch.resolve("spell.md").writeText("A teh wrnog line of prose.\n\n```\nteh wrnog in code\n```\n")
        val tab = host.opened("spell.md")
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        fun picture() = onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureToImage().toAwtImage()
        fun differs(a: java.awt.image.BufferedImage, b: java.awt.image.BufferedImage, rows: IntRange): Int {
            var count = 0
            for (y in rows) for (x in 70 until a.width) if (a.getRGB(x, y) != b.getRGB(x, y)) count++
            return count
        }
        toolkit.ui.spell.SpellChecking.use(null)
        try {
            for (mode in listOf(MarkdownMode.LIVE, MarkdownMode.SOURCE)) {
                tab.document.markdownMode = mode
                waitForIdle()
                val before = picture()
                // The checker comes: the two words of the prose are underlined, those in the fence are not.
                toolkit.ui.spell.SpellChecking.use(object : toolkit.ui.spell.SpellChecker {
                    override val name = "word list"
                    override fun misspelled(word: String) = word in setOf("teh", "wrnog")
                    override fun suggestions(word: String, limit: Int) = listOf("the")
                    override fun addToDictionary(word: String) {}
                })
                var after = before
                try {
                    waitUntil(timeoutMillis = 15_000) {
                        after = picture()
                        differs(before, after, 0 until before.height) > 0
                    }
                } finally {
                    System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory -> javax.imageio.ImageIO.write(after, "png", java.io.File(directory, "spelling-squiggles-$mode-last.png")) }
                }
                System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
                    java.io.File(directory).mkdirs()
                    javax.imageio.ImageIO.write(after, "png", java.io.File(directory, "spelling-squiggles-$mode.png"))
                }
                // Only the prose line changed: the fence, lower down, is as it was.
                val lowest = (0 until before.height).lastOrNull { y -> differs(before, after, y..y) > 0 } ?: -1
                assertTrue(lowest in 0 until before.height / 2, "$mode: underlined only in the prose, lowest changed row $lowest of ${before.height}")
                toolkit.ui.spell.SpellChecking.use(null)
                waitUntil(timeoutMillis = 15_000) { differs(before, picture(), 0 until before.height) == 0 }
            }
        } finally {
            toolkit.ui.spell.SpellChecking.use(null)
        }
    }

    @Test
    fun aRightClickOnAMisspelledWordOffersItsSuggestionsAndAddAndIgnoreInLiveAndSource() = runComposeUiTest {
        scratch.resolve("menu.md").writeText("teh wrnog line of prose.\n")
        val tab = host.opened("menu.md")
        val editor = tab.document.editor
        toolkit.ui.spell.SpellChecking.use(object : toolkit.ui.spell.SpellChecker {
            override val name = "word list"
            override fun misspelled(word: String) = word in setOf("teh", "wrnog")
            override fun suggestions(word: String, limit: Int) = if (word == "teh") listOf("the", "tech") else emptyList()
            override fun addToDictionary(word: String) {}
        })
        try {
            setContent { EditorTheme { tab.Content(Modifier) } }
            waitForIdle()
            // On the first word, as the pictures show: Live's text starts at x 32 and Source's at 62, whatever the system's fonts are wide.
            for ((mode, x, y) in listOf(Triple(MarkdownMode.LIVE, 42f, 25f), Triple(MarkdownMode.SOURCE, 72f, 8f))) {
                tab.document.markdownMode = mode
                waitForIdle()
                // Right-clicked until the checker has read the text (it does so once typing rests), when the menu opens.
                waitUntil(timeoutMillis = 15_000) {
                    onAllNodes(androidx.compose.ui.test.isRoot()).onLast().performMouseInput { rightClick(androidx.compose.ui.geometry.Offset(x, y)) }
                    waitForIdle()
                    val spelled = onAllNodesWithText("Add to dictionary").fetchSemanticsNodes().isNotEmpty()
                    // The menu opened before the checker had read the text has no spelling rows: put it away and ask again.
                    if (!spelled && onAllNodesWithText("Select all").fetchSemanticsNodes().isNotEmpty()) {
                        onAllNodes(androidx.compose.ui.test.isRoot()).onLast().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Escape) }
                        waitForIdle()
                    }
                    spelled
                }
                onNodeWithText("Ignore").assertExists()
                // The menu opens at once; what it suggests is asked for off the interface's thread.
                val offered = runCatching { waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("tech").fetchSemanticsNodes().isNotEmpty() } }
                assertTrue(offered.isSuccess, "$mode: the suggestions show; the caret at ${editor.primary.caret}, the menu says none: ${onAllNodesWithText("No suggestions").fetchSemanticsNodes().isNotEmpty()}")
                System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
                    java.io.File(directory).mkdirs()
                    javax.imageio.ImageIO.write(onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "spelling-menu-$mode.png"))
                }
                onNodeWithText("the").performMouseInput { click() }
                waitForIdle()
                assertEquals("the wrnog line of prose.\n", editor.text, "$mode: the suggestion replaced the word")
                editor.undo.undo()
                waitForIdle()
                assertEquals("teh wrnog line of prose.\n", editor.text, "$mode: one undo")
            }
        } finally {
            toolkit.ui.spell.SpellChecking.use(null)
        }
    }
}
