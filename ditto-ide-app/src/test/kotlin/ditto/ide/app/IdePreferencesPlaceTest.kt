package ditto.ide.app

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What the IDE keeps of its own (the directories opened lately, its window, its docks) is in one place, `ide` in the
 * product's directory, for the JVM program and the native one alike: both read [idePreferences], whose definition is
 * the toolkit's one for every platform. The native program kept it in `ide/preferences` until 12-13, so it showed none
 * of the directories the JVM program had opened.
 */
class IdePreferencesPlaceTest {
    @Test
    fun theIdeKeepsItsOwnInTheProductsIdeDirectory() {
        val home = Files.createTempDirectory("ide-preferences")
        val property = "dittocode.preferences.home"
        val before = System.getProperty(property)
        toolkit.files.Product.start("dittocode", "isycat")
        System.setProperty(property, home.toString())
        try {
            val program = ideProgram(TestIde)
            idePreferences(program).write("recent-directories", "D:/workspace/project")
            assertEquals("D:/workspace/project", Files.readString(home.resolve("ide").resolve("recent-directories")))
        } finally {
            if (before == null) System.clearProperty(property) else System.setProperty(property, before)
            home.toFile().deleteRecursively()
        }
    }
}
