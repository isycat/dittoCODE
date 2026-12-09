package ditto.ide.module

import toolkit.files.filePath
import com.isycat.editormodule.Log
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The IDE embedded in a host on the editor-module API alone, as dittoCAD or the standalone IDE embeds it: found on the
 * class path, a text file opened in it as a code document, typed in, saved and closed, with no class of moonshine's
 * engine on the class path.
 */
class IdeModuleTest {
    private val scratch: Path = Files.createTempDirectory("ide-module")
    private val dialogs = object : HostDialogs {
        override suspend fun openFile(title: String, directory: toolkit.files.FilePath?, patterns: List<String>, description: String): toolkit.files.FilePath? = null
        override suspend fun saveFile(title: String, suggested: toolkit.files.FilePath, patterns: List<String>, description: String): toolkit.files.FilePath? = null
    }

    @AfterTest
    fun cleanUp() {
        scratch.toFile().deleteRecursively()
    }

    @Test
    fun noEngineClassIsOnTheClassPath() {
        for (engine in listOf("moonshine.project.Project", "moonshine.editor.engine.ProjectContext", "moonshine.shader.dsl.ShaderModule", "moonshine.ide.engine.ShaderLanguage")) {
            assertFailsWith<ClassNotFoundException>(engine) { Class.forName(engine) }
        }
    }

    @Test
    fun aHostFindsTheIdeAndOpensATextFileAsCode() {
        val modules = ServiceLoader.load(EditorExtension::class.java).toList()
        assertTrue(modules.any { it is IdeModule }, "the module is found on the class path: $modules")
        val host = HostDocuments("Notes", HostExtensions.of(modules), Log(), dialogs, CoroutineScope(Dispatchers.Unconfined), platform = com.isycat.editormodule.host.DesktopHost(Dispatchers.Unconfined))
        val file = scratch.resolve("Bag.kt").also { Files.writeString(it, "class Bag\n") }
        host.open(file.filePath)
        val tab = host.front as IdeTab
        assertEquals("Bag.kt", tab.title)
        assertEquals("class Bag\n", tab.text)
        assertTrue(tab.type(tab.text.length, 0, "val x = 1\n"), "typed as a person types")
        assertTrue(tab.dirty)
        assertEquals(com.isycat.editormodule.extension.SaveOutcome.Saved, kotlinx.coroutines.runBlocking { tab.saveAndWait() })
        assertEquals("class Bag\nval x = 1\n", Files.readString(file))
        host.close(tab)
        assertTrue(host.front == null, "closed")
    }
}
