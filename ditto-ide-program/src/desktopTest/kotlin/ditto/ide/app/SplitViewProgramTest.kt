package ditto.ide.app

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.isycat.editormodule.Log
import com.isycat.editormodule.frame.HostScreen
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import ditto.ide.Disk
import ditto.ide.code.CodeThemes
import ditto.ide.module.IdeModule
import ditto.ide.module.IdeTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import toolkit.files.FilePath
import toolkit.files.Product
import toolkit.files.systemFiles
import toolkit.ui.EditorTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Standalone dittoCODE enables split view and renders two files or two views of the same file side by side. */
class SplitViewProgramTest {
    init {
        Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
        installDittoCodeLanguages()
    }

    private val dir = runBlocking { systemFiles.temporaryDirectory("ditto-split-program") }
    private val dialogs = object : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }
    private val program = ideProgram(DittoCodeBrand.NAME, { "A code editor" })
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

    @Test
    fun programEnablesSplitsAndRendersSameFileSideBySide() {
        assertTrue(program.splits, "ideProgram must enable host split view")
        onInterface { CodeThemes.ensureLoaded() }
        val file = dir.resolve("Main.kt")
        val other = dir.resolve("Other.kt")
        Disk.write(file, "fun main() {\n    println(\"left and right\")\n}\n")
        Disk.write(other, "val other = 42\n")
        onInterface {
            host.openDirectory(dir)
            host.open(file)
            host.open(other)
        }
        var time = 0L
        val scene = onInterface {
            ImageComposeScene(1400, 900, Density(1f), sceneDispatcher) {
                EditorTheme { HostScreen(host, program, null, onSearch = {}) }
            }
        }
        try {
            fun step() = onInterface {
                time += 16_666_667L
                scene.render(time).close()
            }
            fun until(what: String, done: () -> Boolean) {
                val since = TimeSource.Monotonic.markNow()
                while (!onInterface { time += 16_666_667L; scene.render(time).close(); done() }) {
                    check(since.elapsedNow() < 30.seconds) { "$what: not after 30 s" }
                    runBlocking { delay(5.milliseconds) }
                }
            }
            until("both files opened") { host.documents.size == 2 }
            val firstTab = host.documents.filterIsInstance<IdeTab>().first { it.file == file }
            val otherTab = host.documents.filterIsInstance<IdeTab>().first { it.file == other }

            // Split two different files side by side and render.
            onInterface { assertTrue(host.split(otherTab)) }
            repeat(5) { step() }
            assertTrue(onInterface { host.splitOf(null).split })

            // Open a second view of Main.kt on the second side too and render live editing across both panes.
            onInterface { assertTrue(host.showTwice(firstTab)) }
            repeat(5) { step() }
            val secondView = onInterface { host.documentsIn(null, second = true).filterIsInstance<IdeTab>().first { it.file == file } }
            onInterface { firstTab.type(0, 0, "// synced\n") }
            repeat(5) { step() }
            assertEquals(onInterface { firstTab.text }, onInterface { secondView.text })

            // Rendered frame is non-blank.
            val rendered = onInterface {
                time += 16_666_667L
                val image = scene.render(time)
                try {
                    val bitmap = Bitmap.makeFromImage(image)
                    try {
                        checkNotNull(bitmap.readPixels()).asList().chunked(4).distinct().size
                    } finally {
                        bitmap.close()
                    }
                } finally {
                    image.close()
                }
            }
            assertTrue(rendered > 2, "split view frame must draw visible content")

            // Closing the second side's tabs unsplits cleanly.
            onInterface {
                host.close(secondView)
                host.close(otherTab)
            }
            repeat(3) { step() }
            assertFalse(onInterface { host.splitOf(null).split })
        } finally {
            onInterface { scene.close() }
        }
    }

    @Test
    fun markdownLiveSplitsSideBySideWithIndependentModesAndSyncedEdits() {
        onInterface { CodeThemes.ensureLoaded() }
        val md = dir.resolve("Notes.md")
        Disk.write(md, "# Heading\n\nFirst paragraph.\n\nSecond paragraph.\n")
        onInterface {
            host.openDirectory(dir)
            host.open(md)
        }
        var time = 0L
        val scene = onInterface {
            ImageComposeScene(1400, 900, Density(1f), sceneDispatcher) {
                EditorTheme { HostScreen(host, program, null, onSearch = {}) }
            }
        }
        try {
            fun step() = onInterface {
                time += 16_666_667L
                scene.render(time).close()
            }
            fun until(what: String, done: () -> Boolean) {
                val since = TimeSource.Monotonic.markNow()
                while (!onInterface { time += 16_666_667L; scene.render(time).close(); done() }) {
                    check(since.elapsedNow() < 30.seconds) { "$what: not after 30 s" }
                    runBlocking { delay(5.milliseconds) }
                }
            }
            until("markdown opened") { host.documents.size == 1 }
            val left = host.documents.filterIsInstance<IdeTab>().single()

            // Open a second view of Notes.md side by side: both start in Markdown Live mode.
            onInterface { assertTrue(host.showTwice(left)) }
            repeat(5) { step() }
            val right = onInterface { host.documentsIn(null, second = true).filterIsInstance<IdeTab>().single() }
            assertTrue(onInterface { left.document.modes?.sourceShown == false })
            assertTrue(onInterface { right.document.modes?.sourceShown == false })

            // Place carets in different paragraphs and edit in left Live pane; right Live pane stays synced without hijacking caret.
            onInterface {
                left.document.editor.selectOne(ditto.ide.code.Place(2, 0))
                right.document.editor.selectOne(ditto.ide.code.Place(4, 3))
            }
            repeat(3) { step() }
            onInterface { assertTrue(left.type(0, 0, "Intro\n\n")) }
            repeat(5) { step() }
            assertEquals(onInterface { left.text }, onInterface { right.text })
            assertEquals(ditto.ide.code.Place(6, 3), onInterface { right.document.editor.primary.caret })

            // Switch right pane to Source while left pane stays in Live; edit from Source and verify Live re-renders cleanly.
            onInterface { right.document.modes?.choose(com.isycat.editormodule.ui.DocumentMode.Source) }
            repeat(3) { step() }
            assertFalse(onInterface { left.document.modes?.sourceShown == true })
            assertTrue(onInterface { right.document.modes?.sourceShown == true })
            onInterface { assertTrue(right.type(right.text.length, 0, "\nTail line.\n")) }
            repeat(5) { step() }
            assertEquals(onInterface { right.text }, onInterface { left.text })

            // Close right pane; left Live pane survives and unsplits cleanly.
            onInterface { host.close(right) }
            repeat(3) { step() }
            assertFalse(onInterface { host.splitOf(null).split })
            assertEquals(onInterface { left.text }, onInterface { left.document.editor.text })
        } finally {
            onInterface { scene.close() }
        }
    }
}
