package ditto.ide.module

import com.isycat.editormodule.Log
import com.isycat.editormodule.extension.SaveOutcome
import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.HostRecovery
import com.isycat.editormodule.host.Runs
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.DiskFailure
import ditto.ide.ProjectFindState
import ditto.ide.TextEncoding
import ditto.ide.TextStore
import ditto.ide.code.Place
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withTimeout
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A save that failed tells the program that asked why, and is said once: to that program, else in the log. */
class FailedSaveTest {
    private val scratch: Path = Files.createTempDirectory("ide-failed-save")
    private val file = scratch.resolve("Bag.kt").also { it.writeText("class Bag\n") }
    private val said = CopyOnWriteArrayList<String>()
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = scratch.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) { said += message }
            override fun error(message: String, failure: Throwable?) { said += message }
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ scratch.filePath }, { emptyMap() }, { null })
    })

    @AfterTest
    fun cleanUp() {
        documents.close()
        file.toFile().setWritable(true)
        scratch.toFile().deleteRecursively()
    }

    private fun typed(): CodeDocument = assertNotNull(documents.openFile(file.filePath)).also { it.editor.buffer.replace(Place(0, 0), Place(0, 0), "//") }

    private fun <T> shown(work: suspend CoroutineScope.() -> T): T = runBlocking(Dispatchers.Swing, work)

    @Test
    fun theHostIsToldWhyAndTheLogIsNotToldAgain() {
        val log = Log()
        val dialogs = object : HostDialogs {
            override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
            override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
        }
        val host = HostDocuments(
            "Test IDE", HostExtensions.of(listOf(IdeModule())), log, dialogs, CoroutineScope(Dispatchers.Unconfined),
            platform = DesktopHost(Dispatchers.Unconfined),
            recovery = HostRecovery(scratch.resolve("recovery").filePath, DesktopHost(Dispatchers.Unconfined).files, Runs.ended("failed")), newMakesDocument = true,
        )
        val tab = shown {
            host.open(file.filePath)
            (host.front as IdeTab).also { it.type(0, 0, "//") }
        }
        file.toFile().setReadOnly()
        val outcome = shown { tab.saveAndWait() }
        assertEquals(SaveOutcome.NotSaved("the file is read-only"), outcome)
        assertEquals(emptyList(), log.entries.filter { it.level == Log.Level.ERROR || it.level == Log.Level.WARNING }.map { it.message })
        assertEquals("class Bag\n", file.readText())
        assertEquals(null, host.told(null), "nor is the person told twice")
        // One nothing waits for shows as the window's notice, until the file is written.
        shown { IdeCode.of(host.documentContext).documents.saveSoon(tab.document)?.await() }
        assertEquals("Could not save Bag.kt: the file is read-only", host.told(null)?.text)
        file.toFile().setWritable(true)
        shown { assertEquals(SaveOutcome.Saved, tab.saveAndWait()) }
        assertEquals(null, host.told(null))
        shown { tab.close() }
    }

    @Test
    fun aStoresFailureIsTheReasonToo() {
        val store = object : TextStore {
            override fun changed(document: CodeDocument, bytes: ByteArray?) = Unit
            override fun save(document: CodeDocument, bytes: ByteArray): Boolean = throw DiskFailure("No space left on device")
            override fun closed(document: CodeDocument) = Unit
        }
        val document = documents.adopt("Bag.kt", "class Sack\n", "class Bag\n", file.filePath, TextEncoding.UTF_8, store)
        assertFalse(shown { documents.saveAndWait(document) })
        assertEquals("No space left on device", document.notSaved)
        assertEquals(emptyList(), said)
        shown { documents.save(document) }
        assertEquals(listOf("Could not save Bag.kt: No space left on device"), said, "said in the log where nothing waits for it")
    }

    @Test
    fun aSaveNothingWaitsForIsSaidInTheLogOnceHoweverOftenItIsTriedByItself() {
        val document = typed()
        file.toFile().setReadOnly()
        shown {
            documents.saveSoon(document)?.await()
            assertEquals(1, said.size, "$said")
            documents.autoSave(document)
            documents.autoSave(document)
            assertEquals(1, said.size, "$said")
            // Asked for again, it is said again.
            documents.saveSoon(document)?.await()
            assertEquals(2, said.size, "$said")
        }
        file.toFile().setWritable(true)
        assertTrue(shown { documents.saveAndWait(document) })
        assertEquals(null, document.notSaved)
        assertEquals("//class Bag\n", file.readText())
    }

    @Test
    fun savingByItselfAloneIsSaidInTheLogOnce() {
        val document = typed()
        file.toFile().setReadOnly()
        shown {
            repeat(3) { documents.autoSave(document) }
            assertEquals(emptyList(), said, "its host may be about to say it")
            withTimeout(10_000) { while (said.isEmpty()) delay(20) }
            documents.autoSave(document)
            delay(CodeDocuments.SAY_MILLIS + 200)
        }
        assertEquals(listOf("Could not save Bag.kt: the file is read-only"), said)
    }

    @Test
    fun oneWriteTwoAskedForIsSaidOnlyToTheOneThatWaits() {
        val document = typed()
        file.toFile().setReadOnly()
        shown {
            // As the keyboard leaves its tab and the host saves it at once.
            documents.autoSave(document, inBackground = true)
            assertFalse(async { documents.autoSaveAndWait(document) }.await())
            // Or once the first had ended.
            documents.autoSave(document)
            assertFalse(documents.autoSaveAndWait(document))
        }
        assertEquals("the file is read-only", document.notSaved)
        shown { delay(CodeDocuments.SAY_MILLIS + 200) }
        assertEquals(emptyList(), said)
    }
}
