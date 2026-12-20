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
import kotlin.test.assertTrue

/**
 * The IDE embedded in a host on the editor-module API alone, as dittoCAD or the standalone IDE embeds it: found on the
 * class path, a text file opened in it as a code document, typed in, saved and closed.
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
    fun theBridgeFindsTheSameLanguagesAsTheProgram() {
        val discovered = ServiceLoader.load(ditto.ide.LanguageModules::class.java).flatMap { it.modules }
        assertEquals(DittoLanguages.modules.sortedBy { it.id }, discovered.sortedBy { it.id })
        DittoLanguages.install()
        for ((extension, id) in mapOf("kt" to "kotlin", "rs" to "rust", "json" to "json", "yaml" to "yaml", "toml" to "toml")) {
            val language = ditto.ide.code.Language.forFile("sample.$extension")
            assertEquals(id, language.id)
            assertEquals(id, ditto.ide.LanguageModule.of(language)?.id)
        }
    }

    @Test
    fun aHostFindsTheIdeAndOpensATextFileAsCode() {
        val modules = ServiceLoader.load(EditorExtension::class.java).toList()
        assertTrue(modules.any { it is IdeModule }, "the module is found on the class path: $modules")
        val extensions = HostExtensions.of(modules)
        // The presets of the programs a person may be used to come with the module, for any host's first start.
        assertEquals(listOf(ditto.ide.keys.KeyPresets.INTELLIJ, ditto.ide.keys.KeyPresets.VS_CODE), extensions.keyPresets.map { it.name })
        val host = HostDocuments("Notes", extensions, Log(), dialogs, CoroutineScope(Dispatchers.Unconfined), platform = com.isycat.editormodule.host.DesktopHost(Dispatchers.Unconfined))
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

    @Test
    fun openingMissingFileReportsFileNotFoundInsteadOfUnsupportedKind() {
        val extensions = HostExtensions.of(listOf(IdeModule()))
        val host = HostDocuments(
            "dittoCODE",
            extensions,
            Log(),
            dialogs,
            CoroutineScope(Dispatchers.Unconfined),
            platform = com.isycat.editormodule.host.DesktopHost(Dispatchers.Unconfined),
        )
        val missing = scratch.resolve("no-such-dir/missing.kt")
        host.open(missing.filePath)
        assertEquals(null, host.front)
        assertEquals("missing.kt does not open: file not found", host.problem)
    }
}
