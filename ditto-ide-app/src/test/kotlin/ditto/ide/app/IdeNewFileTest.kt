package ditto.ide.app

import toolkit.files.path
import toolkit.files.filePath
import com.isycat.editormodule.host.HostDialogs
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** New in the IDE started with no directory open, as on a fresh launch: an empty file at once, which Save asks where to keep. */
class IdeNewFileTest {
    private val directory = Files.createTempDirectory("ditto-ide-new")

    @AfterTest
    fun cleanUp() {
        directory.toFile().deleteRecursively()
    }

    /** Ctrl (Cmd on macOS) and [code] pressed, as the real window's key dispatcher passes a key to the host ([com.isycat.editormodule.host.hostKey]). */
    private fun ctrl(window: IdeTestWindow, code: Int) {
        val canvas = java.awt.Canvas()
        val event = java.awt.event.KeyEvent(canvas, java.awt.event.KeyEvent.KEY_PRESSED, System.currentTimeMillis(), ditto.ide.code.COMMAND_MASK, code, java.awt.event.KeyEvent.CHAR_UNDEFINED)
        ditto.ide.code.onUi { assertTrue(com.isycat.editormodule.host.hostKey(com.isycat.editormodule.host.InputRouter(window.documents, toolkit.ui.TextFocus()) {}, event, interfaceHasKeys = true), "the window takes Ctrl+${java.awt.event.KeyEvent.getKeyText(code)}") }
    }

    @Test
    fun ctrlNOnAFreshLaunchMakesAnUntitledFileThatSaveAsksWhereToKeep() {
        val chosen = directory.resolve("notes.md")
        var offered: Path? = null
        val dialogs = object : HostDialogs {
            override suspend fun openFile(title: String, dir: toolkit.files.FilePath?, patterns: List<String>, description: String): toolkit.files.FilePath? = null
            override suspend fun saveFile(title: String, suggested: toolkit.files.FilePath, patterns: List<String>, description: String): toolkit.files.FilePath? = chosen.filePath.also { offered = suggested.path }
        }
        val window = IdeTestWindow(dialogs = dialogs)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            // As the window's key dispatcher hands it on, with nothing in the window holding the keyboard.
            ctrl(window, java.awt.event.KeyEvent.VK_N)
            scene.frames(5)
            val made = assertNotNull(window.front, "Ctrl+N makes a document in front")
            assertTrue(made.untitled, "never saved")
            assertEquals("Untitled-1", made.name)
            scene.type("# Plan")
            scene.frames(3)
            assertEquals("# Plan", made.text, "what is typed goes in it")
            assertFalse(Files.exists(made.file.path), "nothing is written before Save says where")
            // The menu's New makes the next.
            window.documents.newDocument()
            scene.frames(3)
            assertEquals(listOf("Untitled-1", "Untitled-2"), window.tabs.map { it.name })
            window.front = made
            scene.frames(3)
            ctrl(window, java.awt.event.KeyEvent.VK_S)
            scene.renderUntil("saved where asked") { Files.exists(chosen) }
            scene.frames(3)
            assertEquals("Untitled-1", offered?.fileName?.toString(), "Save as offers its name first")
            assertEquals("# Plan", chosen.readText())
            assertFalse(made.untitled, "it is that file's now")
            assertEquals(chosen.filePath, made.file)
            assertFalse(made.dirty)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-new-saved.png")) }
        }
        window.close()
    }

    /** A new file has nothing to save until something is put in it; Save still writes it empty where asked. */
    @Test
    fun aNewEmptyFileIsNotUnsavedYetSavesEmptyWhenAsked() {
        val chosen = directory.resolve("empty.txt")
        val dialogs = object : HostDialogs {
            override suspend fun openFile(title: String, dir: toolkit.files.FilePath?, patterns: List<String>, description: String): toolkit.files.FilePath? = null
            override suspend fun saveFile(title: String, suggested: toolkit.files.FilePath, patterns: List<String>, description: String): toolkit.files.FilePath? = chosen.filePath
        }
        val window = IdeTestWindow(dialogs = dialogs)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            ctrl(window, java.awt.event.KeyEvent.VK_N)
            scene.frames(5)
            val made = assertNotNull(window.front, "Ctrl+N makes a document in front")
            assertFalse(window.documents.unsaved(window.documents.front!!), "empty: nothing to save")
            scene.type("x")
            scene.frames(3)
            assertTrue(window.documents.unsaved(window.documents.front!!), "something typed in it is unsaved")
            scene.key(java.awt.event.KeyEvent.VK_BACK_SPACE)
            scene.frames(3)
            assertEquals("", made.text)
            assertFalse(window.documents.unsaved(window.documents.front!!), "empty again: nothing to save")
            ctrl(window, java.awt.event.KeyEvent.VK_S)
            scene.renderUntil("saved where asked") { Files.exists(chosen) }
            assertEquals("", chosen.readText(), "an empty file, as asked")
            assertFalse(made.untitled)
        }
        window.close()
    }

    @Test
    fun theStartPageWithNoDirectoryOffersANewFile() {
        val window = IdeTestWindow()
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-start.png")) }
        }
        window.close()
    }
}
