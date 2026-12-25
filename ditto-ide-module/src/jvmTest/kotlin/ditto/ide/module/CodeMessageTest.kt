package ditto.ide.module

import com.isycat.compose.ditto.Tone
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.CodeMessage
import ditto.ide.ProjectFindState
import ditto.ide.code.Place
import ditto.ide.tellAt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the documents tell the person, given to a host that shows it; what is no longer so is put away. */
class CodeMessageTest {
    private val scratch: Path = Files.createTempDirectory("ide-messages")
    private val file = scratch.resolve("Bag.kt").also { it.writeText("class Bag\n") }
    private val told = CopyOnWriteArrayList<CodeMessage>()
    private val logged = CopyOnWriteArrayList<String>()
    private var shows = true
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = scratch.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) { logged += "info $message" }
            override fun warning(message: String) { logged += "warning $message" }
            override fun error(message: String, failure: Throwable?) { logged += "error $message" }
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ scratch.filePath }, { emptyMap() }, { null })
        override fun tell(message: CodeMessage): Boolean = shows.also { if (it) told += message }
        override fun putAway(message: CodeMessage) { told -= message }
    })

    @AfterTest
    fun cleanUp() {
        documents.close()
        file.toFile().setWritable(true)
        scratch.toFile().deleteRecursively()
    }

    private fun opened(): CodeDocument = assertNotNull(documents.openFile(file.filePath))

    private fun type(document: CodeDocument) = document.editor.buffer.replace(Place(0, 0), Place(0, 0), "//")

    private fun <T> shown(work: suspend CoroutineScope.() -> T): T = runBlocking(Dispatchers.Swing, work)

    private val texts get() = told.map { it.tone to it.text }

    @Test
    fun aFailedSaveIsToldUntilTheFileIsWritten() {
        val document = opened()
        type(document)
        file.toFile().setReadOnly()
        shown { documents.saveSoon(document)?.await() }
        assertEquals(listOf(Tone.Failed to "Could not save Bag.kt: the file is read-only"), texts)
        assertFalse(told.single().goes, "it stays until it is solved")
        assertEquals(listOf("error Could not save Bag.kt: the file is read-only"), logged, "the log keeps it")
        file.toFile().setWritable(true)
        shown { documents.saveSoon(document)?.await() }
        assertEquals(emptyList(), texts)
    }

    @Test
    fun aFailedSaveItsHostWaitsForIsTheHostsToSay() {
        val document = opened()
        type(document)
        file.toFile().setReadOnly()
        shown {
            documents.saveSoon(document)?.await()
            assertFalse(documents.saveAndWait(document))
        }
        assertEquals("the file is read-only", document.notSaved)
        assertEquals(emptyList(), texts, "what was told before goes too, so it is not said twice")
    }

    @Test
    fun closingADocumentPutsAwayWhatWasToldOfIt() {
        val document = opened()
        type(document)
        file.writeText("class Sack\n")
        shown { documents.saveSoon(document)?.await() }
        assertEquals(listOf(Tone.Warning to "Bag.kt changed on disk since it was opened, so it was not saved over; reopen it to see the change"), texts)
        shown { document.close() }
        assertEquals(emptyList(), texts)
    }

    @Test
    fun aLinkThatOpensNothingSaysWhy() {
        val document = opened()
        Files.write(scratch.resolve("logo.psd"), byteArrayOf(0, 1, 2, 0, -1, 0))
        assertNull(documents.follow(document, "fields/Old.kt"))
        assertNull(documents.follow(document, "logo.psd"))
        assertEquals(
            listOf(Tone.Failed to "fields/Old.kt is not a file beside Bag.kt", Tone.Failed to "logo.psd is not text, so it did not open in the code editor"),
            texts,
        )
    }

    @Test
    fun whereNoNoticeShowsWhatWasAskedAtTheCaretIsSaidThere() {
        val document = opened()
        shows = false
        documents.tellAt(document.editor, "No implementations found", Tone.Quiet)
        assertEquals("No implementations found", document.editor.hint)
        document.editor.hint = null
        shows = true
        documents.tellAt(document.editor, "No implementations found", Tone.Quiet)
        assertNull(document.editor.hint)
        assertTrue(told.single().goes)
    }
}
