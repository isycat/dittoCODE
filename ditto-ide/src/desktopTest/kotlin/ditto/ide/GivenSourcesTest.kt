package ditto.ide

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Sources a program gives from its memory, on the JVM and natively alike. */
class GivenSourcesTest {
    @AfterTest
    fun cleanUp() {
        GivenSources.give("given-test", emptyMap())
        GivenSources.give("given-other", emptyMap())
    }

    @Test
    fun aProgramsSourcesAreItsLastGivenAndOnNoDisk() {
        val directory = GivenSources.give("given-test", mapOf("render/common.slang" to "module common;\r\nint a;\r\n", "light.slang" to "module light;\n"))
        val other = GivenSources.give("given-other", mapOf("light.slang" to "other"))
        val common = directory.resolve("render/common.slang")
        assertEquals("module common;\nint a;\n", GivenSources.text(common), "its line ends as an editor holds them")
        assertEquals("given-test/render/common.slang", GivenSources.shownName(common))
        assertTrue(common.isAbsolute && GivenSources.isPlace(common))
        assertTrue(!Disk.exists(common) && !Disk.exists(directory), "nothing is written")

        val before = GivenSources.of(directory.resolve("light.slang"))!!.change
        val changes = GivenSources.changes
        assertEquals(directory, GivenSources.give("given-test", mapOf("light.slang" to "module light;\n", "new.slang" to "")))
        assertNull(GivenSources.text(common), "one no longer given is gone")
        assertEquals(before, GivenSources.of(directory.resolve("light.slang"))!!.change, "one given again as it was did not change")
        assertEquals(changes + 1, GivenSources.changes)
        GivenSources.give("given-test", mapOf("light.slang" to "module light;\n", "new.slang" to ""))
        assertEquals(changes + 1, GivenSources.changes, "the same given again changes nothing")

        GivenSources.give("given-test", emptyMap())
        assertTrue(directory !in GivenSources.directories && other in GivenSources.directories)
        assertEquals("other", GivenSources.text(other.resolve("light.slang")), "another's stay")
    }

    @Test
    fun aNameSomeSystemCannotTakeIsRefused() {
        for (name in listOf("", "/a", "a/", "a//b", "../a", "a/./b", "a\\b", "C:/a", "a?", "a ")) {
            assertFailsWith<IllegalArgumentException>(name) { GivenSources.give("given-test", mapOf(name to "")) }
        }
        assertFailsWith<IllegalArgumentException> { GivenSources.give("a/b", mapOf("c" to "")) }
        assertNull(GivenSources.directories.firstOrNull { "given-test" in it.text })
    }
}
