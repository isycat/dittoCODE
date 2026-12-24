package ditto.ide.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.isycat.editormodule.Log
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import ditto.ide.Disk
import ditto.ide.code.CodeThemes
import ditto.ide.code.findProgram
import ditto.ide.markdown.MarkdownModule
import ditto.ide.module.IdeModule
import ditto.ide.module.IdeTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.Product
import toolkit.files.systemFiles
import toolkit.ui.EditorTheme
import toolkit.ui.LocalColors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** A Markdown document's code blocks run in the program itself, on the JVM and natively: by the mouse, by its keys as the keymap has them, and by its bar. */
class NotebookProgramTest {
    init {
        Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
    }

    private val dir = runBlocking { systemFiles.temporaryDirectory("ditto-notebook-program") }
    private val dialogs = object : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }
    private val program = ideProgram(DittoCodeBrand.NAME, { "A code editor" }, {})
    private val host = onInterface {
        HostDocuments(
            DittoCodeBrand.NAME, HostExtensions.of(listOf(IdeModule())), Log(), dialogs, CoroutineScope(Dispatchers.Unconfined), platform = picturePlatform(),
        )
    }

    @AfterTest
    fun cleanUp() {
        onInterface { host.documentContext.close() }
        Disk.deleteTree(dir)
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun blocksRunByMouseKeysAndBar() {
        onInterface { CodeThemes.ensureLoaded() }
        Disk.write(dir.resolve("notes.md"), TEXT)
        onInterface { host.openDirectory(dir) }
        onInterface { host.preview(dir.resolve("notes.md")) }
        var time = 0L
        var scene: ImageComposeScene? = null
        fun until(what: String, done: () -> Boolean) {
            val since = TimeSource.Monotonic.markNow()
            while (!onInterface { scene?.run { time += 16_000_000; render(time).close() }; done() }) {
                check(since.elapsedNow() < 60.seconds) { "$what: not after 60 s" }
                runBlocking { delay(5.milliseconds) }
            }
        }
        until("the file opened") { host.front?.title == "notes.md" }
        val tab = host.front as IdeTab
        val editor = tab.document.editor
        val notebook = MarkdownModule.notebook(tab.document)
        scene = onInterface {
            ImageComposeScene(1200, 900, Density(1f), sceneDispatcher) {
                EditorTheme { CompositionLocalProvider(LocalColors provides program.colors!!) { tab.Content(Modifier.fillMaxSize()) } }
            }
        }
        val drawn = scene
        fun frames(count: Int) = repeat(count) { until("a frame") { true } }
        fun move(x: Float, y: Float) = onInterface { drawn.sendPointerEvent(PointerEventType.Move, Offset(x, y)) }
        fun click(x: Float, y: Float) {
            move(x - 2, y)
            move(x, y)
            frames(2)
            onInterface { drawn.sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true)) }
            onInterface { drawn.sendPointerEvent(PointerEventType.Release, Offset(x, y)) }
            frames(2)
        }
        fun enter(control: Boolean = false, shift: Boolean = false) {
            for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) onInterface { drawn.sendKeyEvent(KeyEvent(Key.Enter, type, isCtrlPressed = control && !Disk.mac, isMetaPressed = control && Disk.mac, isShiftPressed = shift)) }
            frames(2)
        }
        fun output(text: String) = "\n\n<!-- output -->\n```\n$text\n```\n<!-- /output -->\n"
        try {
            frames(5)
            // The caret out of every block, so the Run button is the pointer's.
            onInterface { editor.selectOne(editor.buffer.placeOf(editor.text.length)) }
            frames(3)
            assertTrue(!notebook.started)
            click(RUN_X, FIRST_BLOCK_Y)
            until("the first block run by the mouse") { "\na\n```" + output("42") in editor.text }
            assertEquals(1, Regex("<!-- output").findAll(editor.text).count())

            onInterface { editor.selectOne(editor.buffer.placeOf(editor.text.indexOf("println(\"one\")"))) }
            frames(3)
            enter(shift = true)
            until("the second block run by Shift+Enter") { output("one\n43") in editor.text }
            assertEquals(editor.buffer.placeOf(editor.text.indexOf("var i")), editor.primary.caret, "the caret goes to the next block")

            frames(3)
            enter(control = true)
            until("the endless block run by Ctrl+Enter") { notebook.running }
            frames(3)
            click(BAR_X, BAR_Y)
            until("it stopped from the bar") { !notebook.running && "> [!CAUTION]\n> Error, line 2: Stopped\n" in editor.text }
            // The keys typed nothing: all there is more is what the blocks did, under each.
            assertEquals(TEXT, editor.text.replace(Regex("\n\n<!-- output -->[\\s\\S]*?<!-- /output -->"), ""))

            onInterface { editor.setText(TEXT.replace("while (true) { i++ }", "i + 7"), ditto.ide.code.EditKind.OTHER) }
            frames(3)
            click(BAR_X, BAR_Y)
            until("every block run from the bar") { output("7") in editor.text }
            assertTrue(output("42") in editor.text && output("one\n43") in editor.text, editor.text)

            // Python's, by the machine's own Python where it has one.
            if (listOf("python3", "python").any { findProgram(it) != null }) {
                onInterface { editor.setText(PYTHON, ditto.ide.code.EditKind.OTHER) }
                frames(3)
                click(BAR_X, BAR_Y)
                until("Python's blocks run from the bar") { !notebook.running && Regex("<!-- /output").findAll(editor.text).count() == 2 }
                assertEquals(PYTHON.replace("km\n```\n", "km\n```" + output("walked\n12")).replace("1 / 0\n```\n", "1 / 0\n```\n\n<!-- output -->\n> [!CAUTION]\n> Error, line 2: ZeroDivisionError: division by zero\n<!-- /output -->\n"), editor.text)
            }
        } finally {
            onInterface { drawn.close() }
            scene = null
        }
        // A tab no longer shown saves its text in the background: its file is written before its directory is deleted.
        until("the text saved") { !tab.document.dirty }
    }

    private companion object {
        const val TEXT = "```kotl\nval a = 42\na\n```\n\n```kotl\nprintln(\"one\")\nprintln(a + 1)\n```\n\n```kotl\nvar i = 0\nwhile (true) { i++ }\n```\n\nThe end.\n"

        const val PYTHON = "```python\nkm = 5 + 7\nprint('walked')\nkm\n```\n\n```python\nkm += 1\n1 / 0\n```\n"

        /** Run's place in the first block's corner; Run all's, and Stop's, in the bar over the document. */
        const val RUN_X = 1128f
        const val FIRST_BLOCK_Y = 50f
        const val BAR_X = 655f
        const val BAR_Y = 841f
    }
}
