package ditto.ide.module

import com.isycat.editormodule.Log
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.systemHost
import ditto.ide.LanguageModule
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import toolkit.files.FilePath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The IDE embedded in a host on the editor-module API alone, on every target it is built for: the JVM, native and a browser. */
class IdeDocumentTest {
    private val dialogs = object : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }

    init {
        // The key presets the module gives its host.
        bundledForTests(*listOf("intellij", "vscode").flatMap { ide -> SYSTEMS.getValue(ide).map { "keys/$ide-$it.keys" } }.toTypedArray())
    }

    private val module = IdeModule()
    private val host = HostDocuments(
        "Notes", HostExtensions.of(listOf(module)), Log(), dialogs, CoroutineScope(Dispatchers.Unconfined), platform = systemHost,
    )

    @Test
    fun aNewDocumentIsTypedInAndUndone() {
        assertTrue(host.new(host.extensions.typesFor(FilePath.of("/a.txt")).single()))
        val tab = host.front as IdeTab
        assertEquals("Untitled-1", tab.title)
        assertTrue(tab.type(0, 0, "one\ntwo\n"), "typed as a person types")
        assertEquals("one\ntwo\n", tab.text)
        assertEquals(8, tab.caret, "the caret after what was typed")
        assertTrue(tab.dirty)
        tab.undo.undo()
        assertEquals("", tab.text)
        IdeCode.of(host.documentContext).close()
    }

    @Test
    fun everyLanguageItShipsColoursAsItsFilesAreNamed() {
        for ((extension, id) in mapOf("kt" to "kotlin", "rs" to "rust", "json" to "json", "yaml" to "yaml", "toml" to "toml")) {
            val language = Language.forFile("sample.$extension")
            assertEquals(id, language.id)
            assertEquals(id, LanguageModule.of(language)?.id)
        }
        val tokens = LineTokens()
        Language.forFile("a.kt").lexer().let { it.line("val name = \"text\"", it.start, tokens) }
        assertTrue(tokens.size > 1, "a keyword and a string apart")
    }

    private companion object {
        val SYSTEMS = mapOf(
            "intellij" to listOf("linux-gnome", "linux-kde", "linux-xwin", "macos", "windows"), "vscode" to listOf("linux", "macos", "windows"),
        )
    }
}
