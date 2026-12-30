package ditto.ide.module

import com.isycat.editormodule.extension.SaveOutcome
import ditto.ide.Disk
import ditto.ide.code.Language
import ditto.ide.code.Place
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Split view: two files side by side and two views of the same file sharing text, undo, dirty state and file. */
class SplitViewTest {
    private val scratch = Scratch("split-view")
    private val host = DirectoryHost(scratch.dir)

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.delete()
    }

    @Test
    fun twoFilesSplitSideBySideAndUnsplitWhenSecondSideCloses() {
        val first = host.opened("First.kt".also { scratch.file(it, "val first = 1\n") })
        val second = host.opened("Second.kt".also { scratch.file(it, "val second = 2\n") })
        assertFalse(host.documents.splitOf(null).split)

        assertTrue(host.documents.split(second))
        val split = host.documents.splitOf(null)
        assertTrue(split.split)
        assertEquals(listOf(first), host.documents.documentsIn(null, second = false))
        assertEquals(listOf(second), host.documents.documentsIn(null, second = true))

        host.documents.close(second)
        assertFalse(host.documents.splitOf(null).split)
        assertSame(first, host.documents.front)
    }

    @Test
    fun sameFileShowsInTwoViewsWithSharedTextUndoDirtySaveAndIndependentCarets() {
        val file = scratch.file("Shared.kt", "line 1\nline 2\nline 3\nline 4\n")
        val first = host.opened("Shared.kt")
        assertTrue(host.documents.showsTwice(first))
        assertTrue(host.documents.showTwice(first))

        val split = host.documents.splitOf(null)
        assertTrue(split.split)
        val second = host.documents.documentsIn(null, second = true).single() as IdeTab
        assertNotSame(first, second)
        assertNotSame(first.document, second.document)
        assertNotSame(first.document.editor, second.document.editor)
        assertTrue(host.documents.sameWork(first, second))
        assertEquals(1, host.code.documents.documents.size, "only one canonical document per open file")

        // Independent caret and scroll positions.
        first.document.editor.selectOne(Place(0, 0))
        second.document.editor.selectOne(Place(2, 4))
        first.document.editor.scrollY = 0f
        second.document.editor.scrollY = 420f
        val secondRevealsBefore = second.document.editor.reveals

        // Editing line 0 in the first view updates text & dirty in both and shifts the second view's caret without pulling its scroll.
        assertTrue(first.type(0, 0, "inserted\n"))
        assertEquals("inserted\nline 1\nline 2\nline 3\nline 4\n", first.text)
        assertEquals(first.text, second.text)
        assertTrue(first.dirty)
        assertTrue(second.dirty)
        assertEquals(Place(3, 4), second.document.editor.primary.caret, "second view caret shifted down by one line")
        assertEquals(secondRevealsBefore, second.document.editor.reveals, "sibling edit must not hijack second view scroll")
        assertEquals(420f, second.document.editor.scrollY)

        // Language changes propagate across views and clear stale language-specific errors.
        first.document.hasErrors = true
        first.document.chooseLanguage(Language.PLAIN)
        assertEquals(Language.PLAIN, first.document.editor.language)
        assertEquals(Language.PLAIN, second.document.editor.language)
        assertFalse(first.hasErrors)
        assertFalse(second.hasErrors)
        first.document.chooseLanguage(null)
        assertEquals("kotlin", second.document.editor.language.id)

        // Saving from the second view writes the file and clears dirty on both views.
        assertEquals(SaveOutcome.Saved, awaited { second.saveAndWait() })
        assertEquals(first.text, Disk.text(file))
        assertFalse(first.dirty)
        assertFalse(second.dirty)

        // Typing in the second view then undoing through the shared stack reverts both views.
        assertTrue(second.type(second.text.length, 0, "tail\n"))
        assertTrue(first.dirty)
        assertTrue(second.dirty)
        assertNotNull(first.undo.undo())
        assertEquals("inserted\nline 1\nline 2\nline 3\nline 4\n", second.text)
        assertFalse(first.dirty)
        assertFalse(second.dirty)

        // Closing the first view keeps the second view alive, editable, undoable and savable.
        assertTrue(first.type(0, 0, "from-first\n"))
        host.documents.close(first)
        assertFalse(host.documents.splitOf(null).split)
        assertEquals(1, host.code.documents.documents.size)
        assertSame(second.document, host.code.documents.documents.single())
        assertTrue(second.dirty)
        // Undo of an edit made in the now-closed first view still works cleanly on the surviving view.
        assertNotNull(second.undo.undo())
        assertEquals("inserted\nline 1\nline 2\nline 3\nline 4\n", second.text)
        assertFalse(second.dirty)
        assertTrue(second.type(0, 0, "final\n"))
        assertEquals(SaveOutcome.Saved, awaited { second.saveAndWait() })
        assertEquals("final\ninserted\nline 1\nline 2\nline 3\nline 4\n", Disk.text(file))

        // Closing the last view removes the document completely.
        host.documents.close(second)
        assertNull(host.documents.front)
        assertTrue(host.code.documents.documents.isEmpty())
    }

    @Test
    fun unsavedUnderDeduplicatesSameFileShownInTwoViews() {
        val file = scratch.file("Dup.kt", "val x = 1\n")
        val first = host.opened("Dup.kt")
        assertTrue(host.documents.showTwice(first))
        assertTrue(first.type(0, 0, "// edited\n"))
        val unsaved = host.files.unsavedUnder(listOf(file))
        assertEquals(1, unsaved.size, "unsaved prompt must name a split file once")
    }
}
