package ditto.ide.module

import com.isycat.editormodule.extension.SaveOutcome
import ditto.ide.Disk
import ditto.ide.code.Language
import ditto.ide.code.kotlin.KotlinDialectFiles
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A text file opened in a host on the editor-module API as a code document, typed in, saved and closed, on the JVM and natively. */
class IdeFileTest {
    private val scratch = Scratch("ide-module")
    private val host = DirectoryHost(scratch.dir)

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.delete()
    }

    @Test
    fun aTextFileOpensAsCodeAndSaves() {
        val file = scratch.file("Bag.kt", "class Bag\n")
        host.open(file)
        val tab = host.documents.front as IdeTab
        assertEquals("Bag.kt", tab.title)
        assertEquals("class Bag\n", tab.text)
        assertTrue(tab.type(tab.text.length, 0, "val x = 1\n"), "typed as a person types")
        assertTrue(tab.dirty)
        assertEquals(SaveOutcome.Saved, awaited { tab.saveAndWait() })
        assertEquals("class Bag\nval x = 1\n", Disk.text(file))
        host.documents.close(tab)
        assertNull(host.documents.front, "closed")
    }

    /** Save as: the file it was keeps what it held, and the tab is the new file's, read in the language its name says. */
    @Test
    fun aFileIsSavedAsAnother() {
        val file = scratch.file("Bag.kt", "class Bag\r\n")
        val other = scratch.dir.resolve("bag.md")
        host.open(file)
        val tab = host.documents.front as IdeTab
        tab.type(tab.text.length, 0, "val x = 1\n")
        assertEquals(SaveOutcome.Saved, awaited { tab.saveAndWait(other) })
        assertEquals("class Bag\r\n", Disk.text(file), "left as it was")
        assertEquals("class Bag\r\nval x = 1\r\n", Disk.text(other), "in its line ends")
        assertEquals(listOf<Any>(other, "bag.md", "markdown", false), listOf(tab.file, tab.title, tab.document.editor.language.id, tab.dirty))
        // Saved to the new file from now on.
        tab.type(0, 0, "# ")
        assertTrue(tab.dirty)
        assertEquals(SaveOutcome.Saved, awaited { tab.saveAndWait() })
        assertEquals("# class Bag\r\nval x = 1\r\n", Disk.text(other))
        assertEquals("class Bag\r\n", Disk.text(file))
    }

    /** One that could not be written stays the file's it was, its text unsaved. */
    @Test
    fun aFailedSaveAsLeavesTheFileItWas() {
        val file = scratch.file("a.txt", "a")
        host.open(file)
        val tab = host.documents.front as IdeTab
        tab.type(1, 0, "b")
        // A directory stands there.
        val outcome = awaited { tab.saveAndWait(scratch.directory("taken")) }
        assertTrue(outcome is SaveOutcome.NotSaved, "$outcome")
        assertEquals(listOf<Any>(file, "ab", true), listOf(tab.file, tab.text, tab.dirty))
        assertEquals("a", Disk.text(file))
    }

    @Test
    fun aDialectsFileTheProgramNamesOpensAsKotlin() {
        val plain = scratch.file("Before.ink", "fun f() = 1\n")
        host.open(plain)
        assertEquals("plaintext", (host.documents.front as IdeTab).document.editor.language.id)
        // Given after the languages were read, as well as before.
        KotlinDialectFiles.install(listOf(KotlinDialectFiles("Ink", "ink")))
        try {
            host.open(scratch.file("Blur.ink", "fun f() = 1\n"))
            val tab = host.documents.front as IdeTab
            assertEquals("Blur.ink", tab.title)
            assertEquals("kotlin", tab.document.editor.language.id)
        } finally {
            KotlinDialectFiles.install(emptyList())
        }
        assertEquals(Language.PLAIN, Language.forFile("Blur.ink"))
    }

    @Test
    fun openingMissingFileReportsFileNotFoundInsteadOfUnsupportedKind() {
        host.open(scratch.dir.resolve("no-such-dir/missing.kt"))
        assertNull(host.documents.front)
        assertEquals("missing.kt does not open: file not found", host.documents.problem)
    }
}
