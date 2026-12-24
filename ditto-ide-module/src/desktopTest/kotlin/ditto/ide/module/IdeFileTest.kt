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
