package ditto.ide

import ditto.ide.code.Place
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A save leaves a read-only file as it is and says so, and one it writes keeps who may read, write and run it. */
class ReadOnlyFileTest {
    private val directory = Files.createTempDirectory("ditto-read-only")
    private val said = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) { said += message }
            override fun error(message: String, failure: Throwable?) { said += message }
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
    })
    private val file = directory.resolve("run.sh").also { it.writeText("echo one\n") }
    private val posix = "posix" in directory.fileSystem.supportedFileAttributeViews()

    @AfterEach
    fun cleanUp() {
        documents.close()
        file.toFile().setWritable(true)
        directory.toFile().deleteRecursively()
    }

    private fun typed(): CodeDocument = assertNotNull(documents.openFile(file.filePath)).also { it.editor.buffer.replace(Place(0, 0), Place(0, 0), "#") }

    @Test
    fun aReadOnlyFileIsLeftAsItIsUntilItIsNot() {
        val document = typed()
        if (posix) Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r-xr-xr-x")) else file.toFile().setReadOnly()
        document.save()
        assertEquals("echo one\n", file.readText())
        assertTrue(document.dirty, "its text stays, unsaved")
        assertTrue(said.any { "read-only" in it }, "$said")
        if (posix) assertEquals("r-xr-xr-x", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        file.toFile().setWritable(true)
        document.save()
        assertEquals("#echo one\n", file.readText())
        assertFalse(document.dirty)
    }

    @Test
    fun aSavedScriptStillRuns() {
        if (!posix) return
        val permissions = PosixFilePermissions.fromString("rwxr-x--x")
        Files.setPosixFilePermissions(file, permissions)
        typed().save()
        assertEquals("#echo one\n", file.readText())
        assertEquals(permissions, Files.getPosixFilePermissions(file))
    }
}
