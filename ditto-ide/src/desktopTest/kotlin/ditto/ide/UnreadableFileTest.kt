package ditto.ide

import ditto.ide.code.Place
import ditto.ide.code.Programs
import toolkit.files.FilePath
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A file that is there but cannot be read is neither changed, empty nor gone: a save says why the system refuses, and keeps the text. */
class UnreadableFileTest {
    private val directory = FilePath.of(requireNotNull(Disk.environment("TEMP") ?: Disk.environment("TMPDIR") ?: "/tmp")).resolve("ditto-unreadable-${Random.nextInt().toUInt()}")
    private val inner = directory.resolve("inner")
    private val file = inner.resolve("notes.txt").also {
        Disk.createDirectories(inner)
        Disk.write(it, "one\n")
    }
    private val said = ArrayList<String>()
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) { said += message }
            override fun error(message: String, failure: Throwable?) { said += message }
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory }, { emptyMap() }, { null })
    })

    @AfterTest
    fun cleanUp() {
        documents.close()
        Disk.deleteTree(directory)
    }

    private fun typed(): CodeDocument = assertNotNull(documents.openFile(file)).also { it.editor.buffer.replace(Place(0, 0), Place(0, 0), "#") }

    /** [document]'s save wrote nothing for a reason of the system's, and its text is still here to save. */
    private fun assertRefused(document: CodeDocument) {
        document.save()
        val why = assertNotNull(document.notSaved)
        assertFalse("changed on disk" in why, why)
        assertFalse(document.missing, why)
        assertTrue(document.dirty, "its text stays, unsaved")
        assertEquals("#one\n", document.text)
        assertTrue(said.any { why in it }, "$said")
    }

    private fun assertSaved(document: CodeDocument) {
        document.save()
        assertEquals("#one\n", Disk.text(file))
        assertFalse(document.dirty)
    }

    @Test
    fun aFileAnotherProgramHoldsIsNotSaidToHaveChanged() {
        val document = typed()
        val held = heldByAnotherProgram(file) ?: return
        held.use { assertRefused(document) }
        assertSaved(document)
    }

    @Test
    fun aDirectoryInItsPlaceIsNotReadAsAnEmptyFile() {
        val document = typed()
        Disk.deleteTree(file)
        Disk.createDirectories(file)
        assertRefused(document)
        assertTrue(Disk.isDirectory(file))
    }

    @Test
    fun aFileThePersonMayNotReadIsRefused() = withoutPermission(file, "000", "644") { assertRefused(it) }

    /** Its directory may not be searched, so the system does not say whether the file is there: it is not taken for deleted. */
    @Test
    fun aFileThatCannotBeLookedAtIsNotTakenForDeleted() = withoutPermission(inner, "000", "755") { assertRefused(it) }

    private fun withoutPermission(path: FilePath, without: String, with: String, check: (CodeDocument) -> Unit) {
        if (Disk.windows) return
        val document = typed()
        chmod(without, path)
        try {
            // An administrator reads it all the same.
            if (Disk.bytes(file) != null) return
            check(document)
        } finally {
            chmod(with, path)
        }
        assertSaved(document)
    }

    private fun chmod(mode: String, path: FilePath) = assertEquals(0, Programs.ran(listOf("chmod", mode, path.text), directory).exit)
}

/** [file] held by a program that lets nobody else read or write it, as only Windows lets one; null elsewhere. */
expect fun heldByAnotherProgram(file: FilePath): AutoCloseable?
