package ditto.ide.module

import com.isycat.editormodule.Log
import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.HostRecovery
import com.isycat.editormodule.host.Runs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.moveTo
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An open file another program deleted, renamed or took away with a git switch: its tab says so, and Save asks before it is written back. */
class MissingFileTest {
    private val scratch: Path = Files.createTempDirectory("ide-missing-file")
    private var chosen: FilePath? = null
    private val offered = ArrayList<FilePath>()
    private val dialogs = object : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = chosen.also { offered += suggested }
    }
    private val host = run("first")
    private val file = scratch.resolve("work/src/Bag.kt").also {
        it.parent.createDirectories()
        it.writeText(TEXT)
    }

    @AfterTest
    fun cleanUp() {
        (host.front as? IdeTab)?.close()
        scratch.toFile().deleteRecursively()
    }

    private fun run(name: String) = HostDocuments(
        "Test IDE", HostExtensions.of(listOf(IdeModule())), Log(), dialogs, CoroutineScope(Dispatchers.Unconfined),
        platform = DesktopHost(Dispatchers.Unconfined),
        recovery = HostRecovery(scratch.resolve("recovery").filePath, DesktopHost(Dispatchers.Unconfined).files, Runs.ended(name)), newMakesDocument = true,
    )

    private fun <T> shown(read: () -> T): T {
        var result: Result<T>? = null
        java.awt.EventQueue.invokeAndWait { result = runCatching(read) }
        return result!!.getOrThrow()
    }

    private fun waitFor(what: String, holds: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!shown(holds)) {
            assertTrue(System.nanoTime() < deadline, "waited 10 s for $what")
            Thread.sleep(20)
        }
    }

    private fun open(typed: Boolean): IdeTab = shown {
        host.open(file.filePath)
        (host.front as IdeTab).also { if (typed) it.type(0, 0, "// typed\n") }
    }

    private fun git(vararg arguments: String) {
        val git = ProcessBuilder("git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "core.autocrlf=false", *arguments)
            .directory(scratch.resolve("work").toFile()).redirectErrorStream(true).start()
        val said = git.inputStream.bufferedReader().readText()
        assertEquals(0, git.waitFor(), said)
    }

    /** [away] takes the file; its tab says so, Save asks, and writes only once told where. */
    private fun goes(typed: Boolean, away: () -> Unit) {
        val tab = open(typed)
        val text = if (typed) "// typed\n$TEXT" else TEXT
        away()
        assertFalse(file.exists())
        waitFor("the tab to say its file is gone") { tab.document.missing }
        shown {
            assertEquals("Bag.kt (missing)", tab.title)
            assertEquals(text, tab.text)
            // Asked, and cancelled: nothing is written, nothing let go.
            host.save(tab)
        }
        assertEquals(listOf(file.filePath), offered, "Save asks where, the file it was first")
        assertFalse(file.exists(), "written back only once the person says so")
        shown {
            assertEquals(text, tab.text)
            host.autoSave()
            tab.document.autoSave()
        }
        assertFalse(file.exists(), "nor does saving by itself write it back")
        chosen = file.filePath
        shown { host.save(tab) }
        waitFor("the file to be written") { file.exists() && !tab.document.missing }
        assertEquals(text, file.readText())
        shown {
            assertEquals("Bag.kt", tab.title)
            assertFalse(tab.dirty)
            assertFalse(tab.untitled)
        }
    }

    private fun switched() {
        git("init", "-q", "-b", "with")
        git("commit", "-q", "--allow-empty", "-m", "none")
        git("branch", "without")
        git("add", "src/Bag.kt")
        git("commit", "-q", "-m", "bag")
    }

    @Test
    fun deleted() = goes(typed = false) { file.deleteExisting() }

    @Test
    fun deletedWithUnsavedText() = goes(typed = true) { file.deleteExisting() }

    @Test
    fun renamed() = goes(typed = false) { file.moveTo(file.resolveSibling("Sack.kt")) }

    @Test
    fun renamedWithUnsavedText() = goes(typed = true) { file.moveTo(file.resolveSibling("Sack.kt")) }

    @Test
    fun goneWithAGitSwitch() {
        switched()
        goes(typed = false) { git("switch", "-q", "without") }
    }

    @Test
    fun goneWithAGitSwitchWithUnsavedText() {
        switched()
        goes(typed = true) { git("switch", "-q", "without") }
    }

    @Test
    fun aSaveBeforeItWasSeenGoneWritesNothingAndSaysWhy() {
        val tab = open(typed = true)
        file.deleteExisting()
        shown { host.save(tab) }
        waitFor("the save to end") { host.problem != null }
        assertFalse(file.exists())
        shown {
            assertTrue(tab.document.missing, "found gone by the save itself")
            assertTrue("deleted or moved" in host.problem!!, host.problem)
            host.save(tab)
        }
        assertEquals(listOf(file.filePath), offered, "saved again, it asks where")
    }

    @Test
    fun aFileThatComesBackIsItsTabsAgain() {
        switched()
        val tab = open(typed = false)
        git("switch", "-q", "without")
        waitFor("the tab to say its file is gone") { tab.document.missing }
        git("switch", "-q", "with")
        waitFor("the file to be its tab's again") { !tab.document.missing }
        shown {
            assertFalse(tab.dirty)
            assertEquals("Bag.kt", tab.title)
        }
        file.deleteExisting()
        waitFor("the tab to say its file is gone") { tab.document.missing }
        file.writeText("class Other\n")
        waitFor("what it now holds to be read") { !tab.document.missing && tab.text == "class Other\n" }
    }

    @Test
    fun unsavedTextStaysWhereAnotherFileComesInItsPlace() {
        val tab = open(typed = true)
        file.deleteExisting()
        waitFor("the tab to say its file is gone") { tab.document.missing }
        file.writeText("class Other\n")
        waitFor("the file to be seen back") { !tab.document.missing }
        shown {
            assertEquals("// typed\n$TEXT", tab.text)
            assertTrue(tab.dirty)
            host.save(tab)
        }
        waitFor("the save to end") { host.problem != null }
        assertEquals("class Other\n", file.readText(), "never saved over what another program wrote")
    }

    @Test
    fun closingItsTabAsksAboutUnsavedTextAndACrashKeepsIt() {
        val tab = open(typed = true)
        file.deleteExisting()
        waitFor("the tab to say its file is gone") { tab.document.missing }
        shown {
            host.close(tab)
            assertTrue(host.asking != null, "asked before its text goes")
            host.cancelAsked()
            host.keepUnsaved()
        }
        shown {
            val next = run("next")
            next.openLeftUnsaved()
            assertEquals("// typed\n$TEXT", (next.front as IdeTab).text)
        }
    }

    private companion object {
        const val TEXT = "class Bag\n"
    }
}
