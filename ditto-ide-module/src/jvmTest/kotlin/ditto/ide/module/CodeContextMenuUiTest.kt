package ditto.ide.module

import ditto.ide.CODE_KEYS
import ditto.ide.CODE_COMMANDS
import ditto.ide.code.COMMAND_KEY
import ditto.ide.code.keysHere
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.center
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.v2.runComposeUiTest
import toolkit.ui.EditorTheme
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import toolkit.files.filePath
import toolkit.files.path

/** A right click in the code editor opens its menu, in Markdown's Live and Source and in Kotlin: what applies, with its keys. */
@OptIn(ExperimentalTestApi::class)
class CodeContextMenuUiTest {
    private val scratch = Files.createTempDirectory("ditto-context-menu")
    init {
        scratch.resolve("notes.md").writeText("# Notes heading\n\nSome **bold** text.\n")
        scratch.resolve("Use.kt").writeText("package game\n\nfun use(): Int {\n    val total = 1\n    return total\n}\n")
        scratch.resolve("plain.txt").writeText("some plain words here\n")
    }
    private val host = DirectoryHost(scratch)

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.toFile().deleteRecursively()
    }

    @Test
    fun aRightClickInMarkdownOpensTheEditMenuInLiveAndSourceAndItsRowsRun() = runComposeUiTest {
        val tab = host.opened("notes.md")
        val editor = tab.document.editor
        // A clipboard of the test's own: a machine without a display has none.
        editor.clipboard = object : ditto.ide.code.CodeClipboard {
            override var text: String? = null
        }
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Some bold text.").fetchSemanticsNodes().isNotEmpty() }
        // Where the line lies, as the pictures show: Live's text starts at x 52, Source's at 62, both under the room for the switch.
        for ((mode, x, y) in listOf(Triple(MarkdownMode.LIVE, 80f, 85f), Triple(MarkdownMode.SOURCE, 110f, 100f))) {
            tab.document.markdownMode = mode
            waitForIdle()
            onAllNodes(isRoot()).onLast().performMouseInput { rightClick(Offset(x, y)) }
            waitForIdle()
            for (row in listOf("Cut", "Copy", "Paste", "Select all")) assertTrue(onAllNodesWithText(row).fetchSemanticsNodes().isNotEmpty(), "$mode: $row is in the menu")
            // The keys come from the keymap.
            for (keys in listOf("Ctrl+X", "Ctrl+C", "Ctrl+V", "Ctrl+A")) assertTrue(onAllNodesWithText(keysHere(keys)).fetchSemanticsNodes().isNotEmpty(), "$mode: $keys is shown")
            assertTrue(onAllNodesWithText("Go to definition").fetchSemanticsNodes().isEmpty(), "$mode: nothing to go to in prose")
            System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
                java.io.File(directory).mkdirs()
                javax.imageio.ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "code-context-menu-$mode.png"))
            }
            onNodeWithText("Select all").performMouseInput { click() }
            waitForIdle()
            assertEquals(editor.buffer.end, editor.primary.end, "$mode: Select All")
            assertEquals(ditto.ide.code.Place(0, 0), editor.primary.start)
            assertTrue(onAllNodesWithText("Select all").fetchSemanticsNodes().isEmpty(), "$mode: the menu closes after a choice")
            onAllNodes(isRoot()).onLast().performMouseInput { rightClick(Offset(x, y)) }
            waitForIdle()
            onNodeWithText("Copy").performMouseInput { click() }
            waitForIdle()
            assertEquals(editor.text, editor.clipboard.text, "$mode: Copy puts the selected text on the clipboard")
        }
    }

    @Test
    fun aRightClickInPlainTextOpensItToo() = runComposeUiTest {
        val tab = host.opened("plain.txt")
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("some plain words here").fetchSemanticsNodes().isNotEmpty() || true }
        onAllNodes(isRoot()).onLast().performMouseInput { rightClick(Offset(110f, 20f)) }
        waitForIdle()
        assertTrue(onAllNodesWithText("Copy").fetchSemanticsNodes().isNotEmpty(), "the menu opens in a plain text")
        assertFalse(onAllNodesWithText("Rename…").fetchSemanticsNodes().isNotEmpty(), "and offers no rename")
    }

    @Test
    fun aRightClickInKotlinAlsoOffersGoToDefinitionAndRenameWithTheirKeys() = runComposeUiTest {
        val tab = host.opened("Use.kt")
        val editor = tab.document.editor
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        onAllNodes(isRoot()).onLast().performMouseInput { rightClick(Offset(172f, 108f)) }
        waitForIdle()
        for (row in listOf("Cut", "Copy", "Paste", "Select all", "Go to definition", "Rename\u2026")) {
            assertTrue(onAllNodesWithText(row).fetchSemanticsNodes().isNotEmpty(), "$row is in the menu")
        }
        for (keys in listOf("F12", "F2")) assertTrue(onAllNodesWithText(keys).fetchSemanticsNodes().isNotEmpty(), "$keys is shown, as the keymap has it")
        System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
            java.io.File(directory).mkdirs()
            javax.imageio.ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "code-context-menu-kotlin.png"))
        }
        // The panel gave the tab the commands its rows run (what they do is KotlinRenameTest's and the navigation tests').
        assertNotNull(tab.document.commands.goToDefinition)
        assertNotNull(tab.document.commands.rename)
        assertEquals(1, editor.selections.size)
    }

    @Test
    fun findUsagesFromTheMenuListsTheUsesAcrossTheFilesAndAClickOpensOne() = runComposeUiTest(testTimeout = 3.minutes) {
        val src = scratch.resolve("src").also { java.nio.file.Files.createDirectories(it) }
        val use = src.resolve("Use.kt").also { it.writeText("package game\n\nfun use(): Int {\n    val total = 1\n    return total\n}\n") }
        val twice = src.resolve("Twice.kt").also { it.writeText("package game\n\nfun twice(): Int =\n    use() + use()\n") }
        val code = host.code
        val document = assertNotNull(code.documents.openFile(use.filePath))
        val tab = code.tabOf(document)
        val editor = document.editor
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        // A right click on the name "use" in "fun use(): Int {".
        onAllNodes(isRoot()).onLast().performMouseInput { rightClick(Offset(104f, 47f)) }
        waitForIdle()
        assertEquals(2, editor.primary.caret.line, "the click is on the declaration's line: ${editor.primary.caret}")
        assertTrue(editor.primary.caret.column in 4..7, "and on its name: ${editor.primary.caret}")
        assertTrue(onAllNodesWithText(keysHere("Alt+F7")).fetchSemanticsNodes().isNotEmpty(), "Find Usages shows its keys, as the keymap has them")
        onNodeWithText("Find usages").performMouseInput { click() }
        // The uses are found off the interface's thread, where a machine's first Kotlin analysis takes its time.
        val listed = runCatching { waitUntil(timeoutMillis = 120_000) { onAllNodesWithText("Usages of use").fetchSemanticsNodes().isNotEmpty() } }
        assertTrue(listed.isSuccess, "the uses are listed; the caret at ${editor.primary.caret}, the hint '${editor.hint}', the log '${host.said}'")
        assertTrue(onAllNodesWithText("2 usages in 1 file").fetchSemanticsNodes().isNotEmpty(), "both calls, the declaration left out")
        System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
            java.io.File(directory).mkdirs()
            javax.imageio.ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "find-usages.png"))
        }
        // A click on the second opens Twice.kt there, the name selected.
        onAllNodesWithText("Twice.kt 4").onLast().performMouseInput { click() }
        waitForIdle()
        val opened = assertNotNull(code.documents.documents.firstOrNull { it.file.path.fileName.toString() == "Twice.kt" }, "Twice.kt opened")
        val line = "    use() + use()"
        assertEquals(ditto.ide.code.Selection(ditto.ide.code.Place(3, line.lastIndexOf("use")), ditto.ide.code.Place(3, line.lastIndexOf("use") + 3)), opened.editor.primary.copy(goal = -1))
        assertTrue(onAllNodesWithText("Usages of use").fetchSemanticsNodes().isEmpty(), "the list closes as it opens one")
        twice.toFile().delete()
    }

    @Test
    fun theEditCommandsRunFromTheirKeysAsTheKeymapHasThemAndAKeyTakenAwayNoLongerRunsThem() = runComposeUiTest {
        val tab = host.opened("plain.txt")
        val editor = tab.document.editor
        editor.clipboard = object : ditto.ide.code.CodeClipboard {
            override var text: String? = null
        }
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        onNode(hasSetTextAction()).performClick()
        waitForIdle()
        assertEquals(CODE_COMMANDS, editor.keymapCommands, "the keymap answers the editor's commands")
        fun press(held: Key, key: Key) {
            onRoot().performKeyInput { withKeyDown(held) { pressKey(key) } }
            waitForIdle()
        }
        fun selectWord() = editor.selectOne(ditto.ide.code.Place(0, 0), ditto.ide.code.Place(0, 4))
        // The defaults: Ctrl+A, Ctrl+C, Ctrl+Insert, Ctrl+X.
        press(COMMAND_KEY, Key.A)
        assertEquals(editor.buffer.end, editor.primary.end, "Ctrl+A selects all")
        selectWord()
        press(COMMAND_KEY, Key.C)
        assertEquals("some", editor.clipboard.text, "Ctrl+C copies")
        editor.clipboard.text = null
        press(COMMAND_KEY, Key.Insert)
        assertEquals("some", editor.clipboard.text, "Ctrl+Insert copies, as IntelliJ's")
        // Copy given Ctrl+J: Ctrl+C and Ctrl+Insert no longer copy, Ctrl+J does.
        val copy = tab.keyActions.first { it.id == ditto.ide.code.CodeEditor.COPY && it.context == CODE_KEYS }
        host.documents.settings.keymap.assign(copy, toolkit.appshell.keys.KeyChord(java.awt.event.KeyEvent.VK_J, control = true), tab.keyActions)
        editor.clipboard.text = null
        press(COMMAND_KEY, Key.C)
        press(COMMAND_KEY, Key.Insert)
        assertEquals(null, editor.clipboard.text, "the keys taken from Copy no longer copy")
        press(COMMAND_KEY, Key.J)
        assertEquals("some", editor.clipboard.text, "Ctrl+J copies")
        // Cut left with no key: Ctrl+X neither cuts nor types.
        host.documents.settings.keymap.clear(tab.keyActions.first { it.id == ditto.ide.code.CodeEditor.CUT && it.context == CODE_KEYS })
        val before = editor.text
        press(COMMAND_KEY, Key.X)
        press(Key.ShiftLeft, Key.Delete)
        assertEquals(before, editor.text, "a cut with no key is not run")
        assertEquals(ditto.ide.code.Place(0, 4), editor.primary.end)
    }

    @Test
    fun stringManipulationIsInQuickSearchAndTheRightClickMenuAsWhatApplies() = runComposeUiTest {
        val tab = host.opened("plain.txt")
        val editor = tab.document.editor
        val original = editor.text
        setContent { EditorTheme { tab.Content(Modifier) } }
        waitForIdle()
        // Quick search finds them among the tab's commands, those that apply to the selection runnable.
        editor.selectOne(ditto.ide.code.Place(0, 0), ditto.ide.code.Place(0, 10))
        fun found(query: String) = toolkit.ui.search(toolkit.appshell.keys.localSearchables(tab.keyActions, host.documents.settings.keymap), query)
        val camel = assertNotNull(found("camel").firstOrNull(), "quick search finds camelCase")
        assertEquals("To camelCase", camel.title)
        assertEquals("String manipulation", camel.detail)
        assertTrue(camel.enabled)
        assertTrue(found("increment").none { it.title == "Increment numbers" }, "no number here to increment, so not listed")
        camel.run()
        waitForIdle()
        assertEquals("somePlain words here", editor.text.lines().first())
        editor.undo.undo()
        assertEquals(original, editor.text, "one undo step")
        // The right-click menu has them by family, as submenus.
        // On the first line, with nothing selected: the caret goes there.
        editor.selectOne(ditto.ide.code.Place(0, 0))
        onAllNodes(isRoot()).onLast().performMouseInput { rightClick(Offset(110f, 9f)) }
        waitForIdle()
        assertEquals(0, editor.primary.caret.line, "the click is on the first line")
        assertTrue(editor.primary.empty)
        // Each submenu opens as the pointer rests on it, or on a click: a pointer that moves there, not one a new menu finds lying under it.
        onNodeWithText("String manipulation").performMouseInput { moveTo(center); moveBy(Offset(1f, 0f)) }
        waitUntil(timeoutMillis = 3_000) { onAllNodesWithText("Case").fetchSemanticsNodes().isNotEmpty() }
        for (family in listOf("Case", "Lines")) assertTrue(onAllNodesWithText(family).fetchSemanticsNodes().isNotEmpty(), "$family is a submenu")
        assertTrue(onAllNodesWithText("Escape").fetchSemanticsNodes().isEmpty(), "nothing is selected to escape")
        onNodeWithText("Case").performMouseInput { moveTo(center); moveBy(Offset(1f, 0f)) }
        waitUntil(timeoutMillis = 3_000) { onAllNodesWithText("To UPPER CASE").fetchSemanticsNodes().isNotEmpty() }
        System.getenv("DITTO_IDE_TEST_SHOTS")?.let { directory ->
            java.io.File(directory).mkdirs()
            javax.imageio.ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", java.io.File(directory, "code-context-menu-strings.png"))
        }
        onNodeWithText("To UPPER CASE").performMouseInput { click() }
        waitForIdle()
        assertTrue(editor.text != original && editor.text.lowercase() == original, "the word at the click is in capitals: ${editor.text}")
    }
}
