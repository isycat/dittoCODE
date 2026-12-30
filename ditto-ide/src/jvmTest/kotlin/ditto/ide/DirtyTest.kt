package ditto.ide

import toolkit.files.FilePath
import toolkit.files.path
import toolkit.files.filePath
import ditto.ide.code.Place
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlinx.coroutines.async
import kotlinx.coroutines.swing.Swing
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A document is unsaved exactly while its text differs from its file's, however it got there, and finding so costs no pass over a huge text. */
class DirtyTest {
    private val directory = Files.createTempDirectory("ditto-dirty")
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) {
                said += message
            }
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
    })

    /** What the documents' log was told. */
    private val said = java.util.concurrent.CopyOnWriteArrayList<String>()

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private fun open(text: String): CodeDocument {
        val file = directory.resolve("data.json").also { it.writeText(text) }
        return assertNotNull(documents.openFile(file.filePath))
    }

    @Test
    fun typingAndTakingItBackLeavesItSaved() {
        val document = open((1..200).joinToString("\n") { "\"line\": $it," })
        val editor = document.editor
        assertFalse(document.dirty)
        editor.buffer.replace(Place(100, 3), Place(100, 3), "x")
        assertTrue(document.dirty)
        editor.buffer.replace(Place(100, 3), Place(100, 4), "")
        assertFalse(document.dirty, "the same text again is saved")
        // A change of the same length, the lines around it moved: still unsaved, then saved once put back.
        editor.buffer.replace(Place(10, 0), Place(10, 1), "Q")
        editor.buffer.replace(Place(150, 0), Place(150, 0), "a\nb")
        editor.buffer.replace(Place(150, 0), Place(151, 1), "")
        assertTrue(document.dirty)
        editor.buffer.replace(Place(10, 0), Place(10, 1), "\"")
        assertFalse(document.dirty)
    }

    @Test
    fun changesOfTheSameLengthFarApartAreSeen() {
        val document = open((1..200).joinToString("\n") { "item $it" })
        val buffer = document.editor.buffer
        buffer.replace(Place(5, 0), Place(5, 1), "J")
        assertTrue(document.dirty)
        buffer.replace(Place(5, 0), Place(5, 1), "i")
        assertFalse(document.dirty)
        // Lines taken out above a change, put back below it: same length, different text.
        buffer.replace(Place(20, 0), Place(21, 0), "")
        buffer.replace(Place(180, 0), Place(180, 0), "item 21\n")
        assertEquals(document.saved.length, buffer.length)
        assertTrue(document.dirty)
    }

    @Test
    fun aNewSavedTextIsComparedWhole() {
        val document = open("one\ntwo")
        document.editor.buffer.replace(Place(1, 0), Place(1, 3), "TWO")
        assertTrue(document.dirty)
        document.saved = "one\nTWO"
        assertFalse(document.dirty)
        document.saved = "ONE\nTWO"
        assertTrue(document.dirty)
    }

    @Test
    fun aSaveLeavesItSavedAndOnlyLaterChangesCount() {
        val document = open((1..300).joinToString("\n") { "row $it" })
        val buffer = document.editor.buffer
        buffer.replace(Place(3, 0), Place(3, 0), "x")
        documents.save(document)
        assertFalse(document.dirty)
        assertEquals(buffer.text, document.file.path.toFile().readText())
        buffer.replace(Place(250, 0), Place(250, 0), "y")
        assertTrue(document.dirty)
        buffer.replace(Place(250, 0), Place(250, 1), "")
        assertFalse(document.dirty)
    }

    @Test
    fun textTypedWhileASaveIsWrittenInTheBackgroundStaysUnsaved() {
        val document = open((1..300).joinToString("\n") { "row $it" })
        val buffer = document.editor.buffer
        buffer.replace(Place(3, 0), Place(3, 0), "x")
        val written = buffer.text
        java.awt.EventQueue.invokeAndWait {
            documents.saveSoon(document)
            // Typed before the write ends: the same length as what is written, so only the lines it changed tell.
            buffer.replace(Place(200, 0), Place(200, 1), "R")
        }
        val deadline = System.nanoTime() + 10_000_000_000L
        while (document.saved != written && System.nanoTime() < deadline) java.awt.EventQueue.invokeAndWait {}
        assertEquals(written, document.file.path.toFile().readText())
        java.awt.EventQueue.invokeAndWait {
            assertTrue(document.dirty, "what was typed during the write is not in the file")
            buffer.replace(Place(200, 0), Place(200, 1), "r")
            assertFalse(document.dirty)
        }
    }

    @Test
    fun savesOneAfterAnotherEachWriteTheirText() {
        val document = open((1..300).joinToString("\n") { "row $it" })
        val buffer = document.editor.buffer
        java.awt.EventQueue.invokeAndWait {
            buffer.replace(Place(3, 0), Place(3, 0), "a")
            documents.saveSoon(document)
            buffer.replace(Place(4, 0), Place(4, 0), "b")
            documents.saveSoon(document)
            buffer.replace(Place(5, 0), Place(5, 0), "c")
            // A save that waits, behind the two still being written: it is not taken for a change made on disk.
            documents.save(document)
            assertFalse(document.dirty)
        }
        val written = java.awt.EventQueue.invokeAndWait {}.let { buffer.text }
        assertEquals(written, document.file.path.toFile().readText())
        java.awt.EventQueue.invokeAndWait {}
        java.awt.EventQueue.invokeAndWait { assertEquals(written, document.saved); assertFalse(document.dirty) }
    }

    @Test
    fun aFileAnotherProgramChangedIsNotSavedOver() {
        val document = open("one\ntwo")
        document.editor.buffer.replace(Place(0, 0), Place(0, 0), "x")
        document.file.path.writeText("changed elsewhere, longer")
        document.save()
        assertEquals("changed elsewhere, longer", document.file.path.toFile().readText())
        assertTrue(document.dirty)
    }

    @Test
    fun savingByItselfSaysItWroteTheTextAsItStoodThoughMoreWasTypedMeanwhile() {
        val document = open("one")
        val written = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Swing) {
            document.editor.buffer.replace(Place(0, 3), Place(0, 3), "!")
            val save = async { documents.autoSaveAndWait(document) }
            kotlinx.coroutines.yield()
            document.editor.buffer.replace(Place(0, 4), Place(0, 4), "?")
            save.await()
        }
        assertTrue(written)
        assertEquals("one!", document.file.path.toFile().readText())
        java.awt.EventQueue.invokeAndWait { assertTrue(document.dirty) }
    }

    @Test
    fun savingByItselfTwiceAtOnceWritesOnceAndTextTypedBetweenIsWrittenToo() {
        val document = open("one")
        fun saved() = said.count { it.startsWith("Saved") }
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Swing) {
            document.editor.buffer.replace(Place(0, 3), Place(0, 3), "!")
            // As a tab that goes with the keyboard in it asks: its keyboard left, and it went.
            documents.autoSave(document, inBackground = true)
            assertTrue(documents.autoSaveAndWait(document))
            assertFalse(document.dirty)
            assertEquals(1, saved())
            document.editor.buffer.replace(Place(0, 4), Place(0, 4), "?")
            documents.autoSave(document, inBackground = true)
            document.editor.buffer.replace(Place(0, 5), Place(0, 5), "?")
            assertTrue(documents.autoSaveAndWait(document))
            assertFalse(document.dirty)
        }
        assertEquals("one!??", document.file.path.toFile().readText())
        assertEquals(3, saved())
    }

    @Test
    fun aChangeOfTheSameSizeAtOnceIsNotSavedOverEither() {
        val document = open("one\ntwo")
        val modified = Files.getLastModifiedTime(document.file.path)
        document.editor.buffer.replace(Place(0, 0), Place(0, 0), "x")
        document.file.path.writeText("ONE\ntwo")
        // As a tool that keeps the time does: size and time as they were.
        Files.setLastModifiedTime(document.file.path, modified)
        document.save()
        assertEquals("ONE\ntwo", document.file.path.toFile().readText())
        assertTrue(document.dirty)
    }

    @Test
    fun lineEndsAndByteOrderMarkAreWrittenAsTheFileHadThem() {
        val file = directory.resolve("crlf.txt")
        Files.write(file, byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "one\r\ntwo\r\n".toByteArray())
        val document = assertNotNull(documents.openFile(file.filePath))
        assertFalse(document.dirty, "a file with \\r\\n line ends is saved as it opens")
        assertEquals("one\ntwo\n", document.saved)
        document.editor.buffer.replace(Place(1, 3), Place(1, 3), "!")
        document.save()
        assertContentEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "one\r\ntwo!\r\n".toByteArray(), Files.readAllBytes(file))
        assertFalse(document.dirty)
        // Saved again with nothing changed on disk: the file is not read to be compared, and holds the new text.
        document.editor.buffer.replace(Place(0, 0), Place(0, 0), "0")
        document.save()
        assertEquals("0one\r\ntwo!\r\n", String(Files.readAllBytes(file)).removePrefix("\uFEFF"))
    }

    @Test
    fun splitViewsShareFileMarksAndHandOffPrimaryViewOnClose() {
        val first = open("line0\nline1\nline2\n")
        val second = documents.anotherView(first)
        assertTrue(first.isPrimaryView)
        assertFalse(second.isPrimaryView)
        assertEquals(first.shared.kotlinAnalysed, second.shared.kotlinAnalysed)

        val marks1 = DocumentMarks(first.shared.marks)
        val marks2 = DocumentMarks(second.shared.marks)
        marks1.problems = ditto.ide.code.anchoredMarks(listOf(ditto.ide.code.CodeMark(Place(1, 0), Place(1, 5), error = true, message = "err")))
        assertEquals(1, marks2.problems.toList().size, "second split view sees shared problems immediately")

        // Editing once shifts the shared problem mark exactly once (line 1 -> line 2, not line 3).
        second.editor.buffer.replace(Place(0, 0), Place(0, 0), "inserted\n")
        val shifted = marks2.problems.toList()
        assertEquals(1, shifted.size)
        assertEquals(Place(2, 0), shifted[0].start)

        // Occurrence stripes remain independent per split view.
        marks1.stripes = listOf(ditto.ide.code.CodeStripe(0, ditto.ide.code.DefaultKeys.IDENTIFIER, 0))
        assertTrue(marks2.stripes.isEmpty(), "stripes stay per-view")

        // Closing the primary view hands leadership to the second view without dropping shared marks.
        documents.close(first)
        assertTrue(second.isPrimaryView)
        assertEquals(1, marks2.problems.toList().size)
    }

    @Test
    fun closingASplitViewDetachesItsEditorFromTheSharedBuffer() {
        val first = open("line0\nline1\nline2\n")
        val second = documents.anotherView(first)
        first.editor.selectOne(Place(1, 0))
        second.editor.selectOne(Place(2, 0))
        documents.close(first)
        // Editing before line 1 in the surviving view must shift second's caret, not the closed first view's.
        second.editor.buffer.replace(Place(0, 0), Place(0, 0), "inserted\n")
        assertEquals(Place(1, 0), first.editor.primary.caret, "closed split view must be detached from shared buffer")
        assertEquals(Place(3, 0), second.editor.primary.caret, "surviving split view keeps tracking shared edits")
    }

    @Test
    fun idleAutoSaveRunsForPlainFileAndSplitView() {
        val wasEnabled = toolkit.ui.AutoSave.enabled
        val wasWait = toolkit.ui.AutoSave.wait
        var gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var waiting = kotlinx.coroutines.CompletableDeferred<Unit>()
        toolkit.ui.AutoSave.enabled = true
        toolkit.ui.AutoSave.wait = {
            waiting.complete(Unit)
            gate.await()
        }
        try {
            val first = open("hello")
            val second = documents.anotherView(first)
            kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Swing) {
                ditto.ide.code.CodeActions.type(first.editor, "!")
                kotlinx.coroutines.withTimeout(5_000) { waiting.await() }
                gate.complete(Unit)
                val deadline = System.nanoTime() + 5_000_000_000L
                while (first.dirty && System.nanoTime() < deadline) kotlinx.coroutines.delay(5)
                assertFalse(first.dirty, "plain file idle auto-save should write changes")
                assertEquals("!hello", first.file.path.toFile().readText())

                // Now edit in the second split view after closing the first.
                documents.close(first)
                gate = kotlinx.coroutines.CompletableDeferred()
                waiting = kotlinx.coroutines.CompletableDeferred()
                second.editor.selectOne(Place(0, 6))
                ditto.ide.code.CodeActions.type(second.editor, "?")
                kotlinx.coroutines.withTimeout(5_000) { waiting.await() }
                gate.complete(Unit)
                val deadline2 = System.nanoTime() + 5_000_000_000L
                while (second.dirty && System.nanoTime() < deadline2) kotlinx.coroutines.delay(5)
                assertFalse(second.dirty, "split view idle auto-save should write changes")
                assertEquals("!hello?", second.file.path.toFile().readText())
            }
        } finally {
            toolkit.ui.AutoSave.wait = wasWait
            toolkit.ui.AutoSave.enabled = wasEnabled
        }
    }
}
