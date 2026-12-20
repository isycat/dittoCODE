package ditto.ide.app

import toolkit.appshell.FileTypesSystem
import toolkit.files.FilePath
import toolkit.shell.FileOpener
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KotlFileTypesTest {
    @Test
    fun kotlTakesDefaultAndCombinesWithIdeCodeFiles() {
        val kotl = KotlFiles()
        assertTrue(kotl.takesDefault)
        assertEquals(listOf("kotl"), kotl.fileTypes.map { it.extension })

        val code = IdeCodeFiles()
        assertFalse(code.takesDefault)
        assertTrue(listOf("kt", "kts", "rs", "md").all { ext -> code.fileTypes.any { it.extension == ext } })

        val registered = LinkedHashSet<String>()
        val fake = object : FileTypesSystem {
            override fun associated(app: FileOpener, launcher: FilePath): Boolean = app.id in registered
            override fun associate(app: FileOpener, launcher: FilePath): List<String> {
                registered += app.id
                return listOf("associated ${app.id}")
            }
        }
        val composite = CompositeFileTypesSystem(fake, listOf(code))
        val launcher = FilePath.of("/apps/ditto-ide")
        assertFalse(composite.associated(kotl, launcher))
        val lines = composite.associate(kotl, launcher)
        assertEquals(listOf("associated kotl", "associated ide"), lines)
        assertTrue(composite.associated(kotl, launcher))
    }
}
