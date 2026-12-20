package ditto.ide.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The files the IDE is listed under Open with for: read from its table, never taking a default, naming to the system only what no system knows. */
class IdeFilesTest {
    @Test
    fun theIdeIsOfferedForCodeAndTakesNoFilesDefault() {
        assertFalse(IdeFiles(TestIde).takesDefault)
        val extensions = IdeFiles(TestIde).fileTypes.map { it.extension }
        assertTrue(listOf("kt", "kts", "kotl", "slang", "md", "rs").all { it in extensions }, extensions.toString())
        assertEquals(listOf("kotl", "slang"), IdeFiles(TestIde).fileTypes.filter { it.declares }.map { it.extension }, "kotl and Slang have no type a system knows")
        assertEquals(extensions.distinct(), extensions)
    }

    @Test
    fun aLineThatIsNoTypeSaysWhich() {
        assertEquals(1, IdeFiles.read("# a comment\nkt\tKotlin\ttext/x-kotlin\torg.kotlinlang.kotlin\tno\n\n").size)
        assertFailsWith<IllegalArgumentException> { IdeFiles.read("kt\tKotlin\ttext/x-kotlin") }
    }
}
