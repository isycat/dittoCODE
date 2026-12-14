package ditto.ide.code.kotlin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KotlinStandardLibraryTest {
    @Test
    fun theStandardLibrarysJarsAreFoundInAClassPathAndNothingElse() {
        val classPath = listOf("/app/kotlin-stdlib-2.3.20.jar", "C:/app/kotlin-stdlib-jdk8-1.9.0.jar", "/app/kotlin-stdlib-common-2.3.20.jar", "/app/kotlin-reflect-2.3.20.jar", "/app/ditto-ide.jar")
        assertEquals(listOf("/app/kotlin-stdlib-2.3.20.jar", "C:/app/kotlin-stdlib-jdk8-1.9.0.jar"), KotlinStandardLibrary.of(classPath))
        // The JVM's own class path, which the JVM program reads, has one.
        assertTrue(KotlinStandardLibrary.of(System.getProperty("java.class.path").split(java.io.File.pathSeparator)).isNotEmpty())
    }
}
