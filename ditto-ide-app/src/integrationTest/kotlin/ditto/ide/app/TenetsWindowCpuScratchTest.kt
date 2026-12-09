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
Scratch (not landed): the tenets GIF in the real window, CPU at rest.
 * The standalone IDE's real window, as [runIde] opens it, off the screen: keys reach it as the system sends them to its
 * surface, through the window's own key hook (the host's dispatcher) and then the interface, not through a test scene.
 */
class TenetsWindowCpuScratchTest {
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
                    ideDocuments(program, scope, preferences = null, IdeParts.of(program, shared = null)).also { state -> directory?.let { state.openDirectory(it.toAbsolutePath().normalize().filePath) } }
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
    fun tenetsGifAtRestInTheRealWindow() {
        val directory = Files.createTempDirectory("tenets-window")
        val text = Files.readString(java.nio.file.Path.of("src/test/resources/markdown/project-tenets.md"))
        val local = System.getProperty("tenets.gif")
        val file = directory.resolve("project-tenets.md")
        if (local != null) {
            Files.copy(java.nio.file.Path.of(local), directory.resolve("g.gif"))
            Files.writeString(file, text.replace("https://i.pinimg.com/originals/b6/03/87/b60387ca59bbe2c1f6681cfe6cdfb25f.gif", "g.gif"))
        } else Files.writeString(file, text)
        withIde(directory) { state, _ ->
            onAwt { state.open(file.filePath) }
            waitFor("the tenets open") { (state.front as? IdeTab)?.document?.name == "project-tenets.md" }
            val document = onAwt { (state.front as IdeTab).document }
            for (mode in listOf(ditto.ide.MarkdownMode.LIVE, ditto.ide.MarkdownMode.PREVIEW)) {
                onAwt {
                    document.markdownMode = mode
                    document.editor.selectOne(document.editor.buffer.placeOf(text.indexOf("![lazy")))
                }
                Thread.sleep(500)
                onAwt { document.editor.selectOne(document.editor.buffer.placeOf(text.indexOf("\n\n", text.indexOf("![lazy")) + 2)) }
                Thread.sleep(6000)
                val threads = java.lang.management.ManagementFactory.getThreadMXBean()
                val before = threads.allThreadIds.associateWith { threads.getThreadCpuTime(it) }
                val process = ProcessHandle.current().info().totalCpuDuration().get().toNanos()
                val wall = System.nanoTime()
                Thread.sleep(10_000)
                val seconds = (System.nanoTime() - wall) / 1e9
                val cpu = (ProcessHandle.current().info().totalCpuDuration().get().toNanos() - process) / 1e9
                val busiest = threads.allThreadIds.map { id -> id to (threads.getThreadCpuTime(id) - (before[id] ?: 0L)) }
                    .sortedByDescending { it.second }.take(6)
                    .joinToString { (id, ns) -> "${threads.getThreadInfo(id)?.threadName}=${ns / 1_000_000} ms" }
                println("window tenets $mode: ${"%.1f".format(seconds)} s at rest, process CPU ${"%.2f".format(cpu)} s (${"%.1f".format(100 * cpu / seconds)}% of a core); busiest: $busiest")
            }
        }
    }

    private companion object { const val HUNG_SECONDS = 120L }
}
