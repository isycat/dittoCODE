package ditto.ide.module

import com.isycat.editormodule.Log
import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.HostRecovery
import com.isycat.editormodule.host.Runs
import ditto.ide.code.Language
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Code typed and not saved as the program crashes: offered as it next starts, opened as it was typed, and in no file until saved. */
class CrashWorkTest {
    private val scratch: Path = Files.createTempDirectory("ide-crash-work")
    private var chosen: FilePath? = null
    private val offered = ArrayList<FilePath>()
    private val dialogs = object : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = chosen.also { offered += suggested }
    }

    @AfterTest
    fun cleanUp() {
        scratch.toFile().deleteRecursively()
    }

    /** A run of a program with the IDE in it, called [name], that ends without quitting. */
    private fun run(name: String) = HostDocuments(
        "Test IDE", HostExtensions.of(listOf(IdeModule())), Log(), dialogs, CoroutineScope(Dispatchers.Unconfined),
        platform = DesktopHost(Dispatchers.Unconfined),
        recovery = HostRecovery(scratch.resolve("recovery").filePath, DesktopHost(Dispatchers.Unconfined).files, Runs.ended(name)), newMakesDocument = true,
    )

    private fun kept(): List<Path> = scratch.resolve("recovery").let { at -> if (Files.exists(at)) Files.walk(at).use { files -> files.filter(Files::isRegularFile).toList() } else emptyList() }

    @Test
    fun aNewFileNeverSavedOpensAgainWithItsText() {
        val crashed = run("crashed")
        crashed.newDocument()
        (crashed.front as IdeTab).type(0, 0, "a plan — 火花\nnot saved")
        crashed.keepUnsaved()

        val next = run("next")
        assertEquals(listOf("Untitled-1"), next.leftTitles)
        next.openLeftUnsaved()
        assertEquals(null, next.problem)
        val tab = next.front as IdeTab
        assertEquals("a plan — 火花\nnot saved", tab.text)
        assertTrue(tab.untitled && next.unsaved(tab), "in no file yet")
        chosen = scratch.resolve("plan.md").filePath
        next.save(tab)
        assertEquals("a plan — 火花\nnot saved", scratch.resolve("plan.md").readText())
        assertFalse(next.unsaved(tab))
        assertEquals(Language.forFile("plan.md"), tab.document.editor.language)
        next.quit()
        assertEquals(emptyList(), kept(), "nothing left once it quits")
    }

    /** What the file holds by then may be newer: it is written over only where the person says so, as Save as asks. */
    @Test
    fun aFilesUnsavedTextOpensAgainBesideWhatTheFileHoldsNow() {
        val file = scratch.resolve("Bag.kt").also { it.writeText("class Bag\r\n") }
        val crashed = run("crashed")
        crashed.open(file.filePath)
        (crashed.front as IdeTab).type(0, 0, "// typed\n")
        crashed.keepUnsaved()
        assertEquals("class Bag\r\n", file.readText(), "not saved")
        file.writeText("class Bag2\r\n")

        val next = run("next")
        assertEquals(listOf("Bag.kt"), next.leftTitles)
        next.openLeftUnsaved()
        val tab = next.front as IdeTab
        assertEquals("Bag.kt", tab.title)
        assertEquals("// typed\nclass Bag\n", tab.text)
        assertEquals(Language.forFile("Bag.kt"), tab.document.editor.language)
        assertEquals("class Bag2\r\n", file.readText())
        chosen = file.filePath
        next.save(tab)
        assertEquals(listOf(file.filePath), offered, "Save asks where, its own file first")
        assertEquals("// typed\r\nclass Bag\r\n", file.readText(), "in the line ends it had")
        assertFalse(next.unsaved(tab))
    }

    @Test
    fun aFilesEncodingIsKept() {
        val latin = "caf\u00e9\n".toByteArray(Charsets.ISO_8859_1)
        val file = scratch.resolve("menu.txt").also { it.writeBytes(latin) }
        val crashed = run("crashed")
        crashed.open(file.filePath)
        (crashed.front as IdeTab).type(0, 0, "th\u00e9 ")
        crashed.keepUnsaved()
        val next = run("next")
        next.openLeftUnsaved()
        chosen = file.filePath
        next.save(next.front!!)
        assertContentEquals("th\u00e9 caf\u00e9\n".toByteArray(Charsets.ISO_8859_1), file.readBytes())
    }
}
