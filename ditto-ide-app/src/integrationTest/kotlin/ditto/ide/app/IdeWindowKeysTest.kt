package ditto.ide.app

import toolkit.files.filePath
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.isycat.editormodule.frame.HostWindows
import com.isycat.editormodule.frame.rememberHostWindowState
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.Pane
import ditto.ide.module.IdeTab
import toolkit.ui.OffScreen
import java.awt.EventQueue
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The standalone IDE's real window, as [runIde] opens it, off the screen: keys reach it as the system sends them to its
 * surface, through the window's own key hook (the host's dispatcher) and then the interface, not through a test scene.
 */
class IdeWindowKeysTest {
    private fun <T> onAwt(block: () -> T): T {
        val done = CompletableFuture<T>()
        EventQueue.invokeLater { runCatching(block).fold({ done.complete(it) }, { done.completeExceptionally(it) }) }
        return done.get(HUNG_SECONDS, TimeUnit.SECONDS)
    }

    /** Waits for [ready], checked on AWT's thread each 50 ms, as the window draws on its own; fails after [HUNG_SECONDS]. */
    private fun waitFor(what: String, ready: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(HUNG_SECONDS)
        while (System.nanoTime() < until) {
            if (onAwt(ready)) return
            Thread.sleep(50)
        }
        check(onAwt(ready)) { "no $what in $HUNG_SECONDS s" }
    }

    private fun canvasOf(component: java.awt.Component): java.awt.Canvas? = when (component) {
        is java.awt.Canvas -> component
        is java.awt.Container -> component.components.firstNotNullOfOrNull(::canvasOf)
        else -> null
    }

    private fun java.awt.Canvas.mouse(id: Int, x: Int, y: Int, modifiers: Int = 0, button: Int = MouseEvent.NOBUTTON) =
        dispatchEvent(MouseEvent(this, id, System.currentTimeMillis(), modifiers, x, y, 1, false, button))

    private fun java.awt.Canvas.click(x: Int, y: Int) {
        mouse(MouseEvent.MOUSE_MOVED, x, y)
        mouse(MouseEvent.MOUSE_PRESSED, x, y, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.BUTTON1)
        mouse(MouseEvent.MOUSE_RELEASED, x, y, 0, MouseEvent.BUTTON1)
    }

    private fun java.awt.Canvas.key(id: Int, code: Int, modifiers: Int, char: Char = KeyEvent.CHAR_UNDEFINED) =
        dispatchEvent(KeyEvent(this, id, System.currentTimeMillis(), modifiers, if (id == KeyEvent.KEY_TYPED) KeyEvent.VK_UNDEFINED else code, char,
            if (id == KeyEvent.KEY_TYPED) KeyEvent.KEY_LOCATION_UNKNOWN else KeyEvent.KEY_LOCATION_STANDARD))

    /** A key pressed, the character it types (if any), and let go, as the system sends them. */
    private fun java.awt.Canvas.press(code: Int, modifiers: Int = 0, char: Char = KeyEvent.CHAR_UNDEFINED) {
        key(KeyEvent.KEY_PRESSED, code, modifiers, char)
        if (char != KeyEvent.CHAR_UNDEFINED) key(KeyEvent.KEY_TYPED, code, modifiers, char)
        key(KeyEvent.KEY_RELEASED, code, modifiers, char)
    }

    /** Alt, then 1 with Alt held, then Alt let go, as Windows' keyboard sends them. */
    private fun java.awt.Canvas.altOne() {
        key(KeyEvent.KEY_PRESSED, KeyEvent.VK_ALT, InputEvent.ALT_DOWN_MASK)
        key(KeyEvent.KEY_PRESSED, KeyEvent.VK_1, InputEvent.ALT_DOWN_MASK)
        key(KeyEvent.KEY_RELEASED, KeyEvent.VK_1, InputEvent.ALT_DOWN_MASK)
        key(KeyEvent.KEY_RELEASED, KeyEvent.VK_ALT, 0)
    }

    /**
     * Opens the IDE's window on [directory] as [runIde] does, off the screen (with none, as a fresh launch opens), runs
     * [test] with its documents and its surface, and closes it.
     */
    private fun withIde(directory: java.nio.file.Path?, test: (HostDocuments, java.awt.Canvas) -> Unit) {
        check(OffScreen.running) { "runs off the screen alone" }
        val made = CompletableFuture<HostDocuments>()
        val program = ideProgram(TestIde)
        lateinit var quit: () -> Unit
        val app = Thread {
            toolkit.ui.host.runApplication {
                quit = ::exitApplication
                val scope = rememberCoroutineScope()
                val state = remember {
                    ideSession(program, scope, IdeParts.of(program, shared = null)).documents.also { state -> directory?.let { state.openDirectory(it.toAbsolutePath().normalize().filePath) } }
                }
                androidx.compose.runtime.CompositionLocalProvider(LocalIdeProduct provides TestIde) {
                    HostWindows(state, program, rememberHostWindowState(null), null) {
                        androidx.compose.runtime.LaunchedEffect(Unit) { made.complete(state) }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val state = made.get(HUNG_SECONDS, TimeUnit.SECONDS)
            val canvas = onAwt { java.awt.Window.getWindows().filter { it.isDisplayable }.firstNotNullOf(::canvasOf) }
            waitFor("the window drawn") { (directory == null || state.docks.paneShown(Pane.LEFT)) && canvas.width > 0 }
            Thread.sleep(500)
            test(state, canvas)
        } finally {
            runCatching { onAwt { quit() } }
            app.join(TimeUnit.SECONDS.toMillis(HUNG_SECONDS))
            directory?.toFile()?.deleteRecursively()
        }
    }

    @Test
    fun ctrlNOnAFreshLaunchMakesANewFile() {
        withIde(null) { state, canvas ->
            assertEquals(null, state.front, "the start shows")
            onAwt { canvas.press(KeyEvent.VK_N, ditto.ide.code.COMMAND_MASK) }
            waitFor("a new file in front") { state.front?.untitled == true }
            assertEquals("Untitled-1", state.front?.title)
        }
    }

    @Test
    fun altOneHidesAndShowsTheFilesInTheRealWindowWithTheKeyboardInTheFilesOrInTheCode() {
        val directory = Files.createTempDirectory("ide-window-keys")
        Files.writeString(directory.resolve("Plan.md"), "# A game\n")
        withIde(directory) { state, canvas ->
            val front = { (state.front as? IdeTab)?.document?.name }
            fun altOneTwice(where: String) {
                for (shown in listOf(false, true)) {
                    onAwt { canvas.altOne() }
                    waitFor("the files ${if (shown) "shown" else "hidden"} by Alt+1 $where") { state.docks.paneShown(Pane.LEFT) == shown }
                }
            }
            // In the files: down the file pane's left edge till the one file is picked.
            var y = 40
            while (onAwt(front) != "Plan.md" && y < 400) {
                onAwt { canvas.click(60, y) }
                Thread.sleep(150)
                y += 11
            }
            assertEquals("Plan.md", onAwt(front), "the file was clicked")
            altOneTwice("in the files")
            // In the code: clicked in.
            onAwt { canvas.click(700, 300) }
            Thread.sleep(300)
            altOneTwice("in the code")
            assertTrue(state.docks.paneShown(Pane.LEFT))
        }
    }

    @Test
    fun aKeyTypedIntoQuickSearchNeverRunsTheDocumentsCommand() {
        val directory = Files.createTempDirectory("ide-window-search-keys")
        val plan = directory.resolve("Plan.md")
        Files.writeString(plan, "A game\nSnow\n")
        withIde(directory) { state, canvas ->
            onAwt { state.open(plan.filePath) }
            waitFor("the file in front") { (state.front as? IdeTab)?.document?.name == "Plan.md" }
            val document = onAwt { (state.front as IdeTab).document }
            Thread.sleep(300)
            // The keyboard in the text, as a click there puts it: Ctrl+1 makes its line a heading.
            onAwt { canvas.click(700, 300) }
            Thread.sleep(300)
            onAwt { document.editor.selectOne(ditto.ide.code.Place(1, 0)) }
            onAwt { canvas.press(KeyEvent.VK_1, ditto.ide.code.COMMAND_MASK) }
            waitFor("Ctrl+1 heard by the text") { document.editor.text == "A game\n# Snow\n" }
            // Quick search open, a word typed into its field, then Ctrl+1 there: the field's key, never the text's.
            // Alt+Space opens it, which macOS types a space of its own with; Cmd+K does there.
            onAwt {
                if (ditto.ide.code.onMac) canvas.press(KeyEvent.VK_K, ditto.ide.code.COMMAND_MASK)
                else canvas.press(KeyEvent.VK_SPACE, InputEvent.ALT_DOWN_MASK, ' ')
            }
            Thread.sleep(300)
            onAwt { "snow".forEach { canvas.press(KeyEvent.getExtendedKeyCodeForChar(it.code), 0, it) } }
            Thread.sleep(300)
            onAwt { canvas.press(KeyEvent.VK_1, ditto.ide.code.COMMAND_MASK) }
            Thread.sleep(300)
            assertEquals("A game\n# Snow\n", onAwt { document.editor.text }, "Ctrl+1 typed in quick search changed the text behind it")
        }
    }

    @Test
    fun theCodesOwnKeysAreItsBeforeTheWindowsInTheRealWindow() {
        val directory = Files.createTempDirectory("ide-window-code-keys")
        val file = directory.resolve("Snow.kt")
        Files.writeString(file, "fun flakes(): Int {\n    return 3\n}\nval more = flakes()\n")
        withIde(directory) { state, canvas ->
            onAwt { state.open(file.filePath) }
            waitFor("the file in front") { (state.front as? IdeTab)?.document?.name == "Snow.kt" }
            val document = onAwt { (state.front as IdeTab).document }
            onAwt { canvas.click(700, 300) }
            waitFor("its folds") { document.editor.folds.all.isNotEmpty() }
            // F12 on a name goes to where it was declared, and files no bug report.
            onAwt { document.editor.selectOne(ditto.ide.code.Place(3, 13)) }
            onAwt { canvas.press(KeyEvent.VK_F12) }
            waitFor("F12 at the declaration") { document.editor.primary.caret.line == 0 }
            // Ctrl+- folds what the caret is in, and leaves the interface its size.
            val size = state.settings.interfaceSize
            onAwt { document.editor.selectOne(ditto.ide.code.Place(1, 4)) }
            onAwt { canvas.press(KeyEvent.VK_MINUS, ditto.ide.code.COMMAND_MASK) }
            waitFor("the function folded") { document.editor.folds.all.any { it.collapsed } }
            assertEquals(size, state.settings.interfaceSize)
        }
    }

    private companion object {
        const val HUNG_SECONDS = 30L
    }
}
