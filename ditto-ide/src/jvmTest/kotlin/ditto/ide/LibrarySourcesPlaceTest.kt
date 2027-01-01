package ditto.ide

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import toolkit.files.filePath

/** The native program finds library sources where the JVM's analysis unpacks them: Install.cache's library-sources. */
class LibrarySourcesPlaceTest {
    @Test
    fun theDirectoryIsTheOneTheJvmUnpacksInto() {
        val apps = Files.createTempDirectory("ditto-apps")
        val property = toolkit.files.Install.propertyOf(EditorSettings.productId)
        val before = System.getProperty(property)
        try {
            // As the launcher names it: the image's parent, not yet normalised.
            System.setProperty(property, apps.resolve("ditto-ide-key").resolve("..").toString())
            val jvm = toolkit.files.Install.cache(ditto.ide.code.kotlin.KotlinCaches.LIBRARY_SOURCES).filePath
            assertEquals(jvm, LibrarySourcesPlace.root())
            assertTrue(LibrarySourcesPlace.holds(jvm.resolve("kotlin-stdlib/abc/kotlin/Collections.kt")))
            assertFalse(LibrarySourcesPlace.holds(apps.resolve("cache/other/A.kt").filePath))
        } finally {
            if (before == null) System.clearProperty(property) else System.setProperty(property, before)
            apps.toFile().deleteRecursively()
        }
    }
}
