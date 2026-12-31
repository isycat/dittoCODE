package ditto.ide.app

import kotlin.test.Test
import kotlin.test.assertEquals

class OldDocumentIconTest {
    private val old = "C:\\L\\ditto\\icons\\dittocode-doc.ico"

    private class Fake(val files: MutableSet<String>, val values: MutableMap<String, String>) : OldIconSystem {
        val deleted = ArrayList<String>()
        var told = 0
        override fun isFile(path: String) = path in files
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String) { values[key] = value }
        override fun delete(path: String) { deleted += path; files -= path }
        override fun changed() { told++ }
    }

    @Test
    fun classesWearingTheOldIconWearTheirProgramsAndTheFileGoes() {
        val system = Fake(
            mutableSetOf(old, "D:\\beside\\dittocode-doc.ico"),
            mutableMapOf(
                "a\\DefaultIcon" to "\"$old\",0",
                "a\\shell\\open\\command" to "\"D:\\one\\ditto-ide.exe\" \"%1\"",
                "b\\DefaultIcon" to "\"$old\",0",
                "b\\shell\\open\\command" to "\"D:\\beside\\ditto-ide.exe\" \"%1\"",
                "c\\DefaultIcon" to "\"D:\\other.ico\",0",
            ),
        )
        leaveAppData("C:\\L", listOf("a", "b", "c", "d"), system)
        assertEquals("\"D:\\one\\ditto-ide.exe\",0", system.values["a\\DefaultIcon"])
        assertEquals("\"D:\\beside\\dittocode-doc.ico\",0", system.values["b\\DefaultIcon"])
        assertEquals("\"D:\\other.ico\",0", system.values["c\\DefaultIcon"])
        assertEquals(listOf(old, "C:\\L\\ditto\\icons", "C:\\L\\ditto"), system.deleted)
        assertEquals(1, system.told)
    }

    @Test
    fun nothingIsTouchedWithoutTheOldFile() {
        val system = Fake(mutableSetOf(), mutableMapOf("a\\DefaultIcon" to "\"$old\",0"))
        leaveAppData("C:\\L", listOf("a"), system)
        assertEquals("\"$old\",0", system.values["a\\DefaultIcon"])
        assertEquals(emptyList(), system.deleted)
    }
}
