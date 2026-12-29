package ditto.ide.code

import java.io.File
import java.net.URLClassLoader
import kotlin.test.Test
import kotlin.test.assertNotNull

/** The system's clipboard is there whichever class the JVM initialises first, the interface's or the platform's file. */
class SystemClipboardTest {
    @Test
    fun theClipboardIsThereWhicheverClassComesFirst() {
        for (first in listOf("ditto.ide.code.Platform_jvmKt", "ditto.ide.code.CodeClipboard")) {
            // Classes initialise once in a JVM: each order has a loader of its own.
            URLClassLoader(classPath(), ClassLoader.getPlatformClassLoader()).use { loader ->
                Class.forName(first, true, loader)
                val companion = Class.forName("ditto.ide.code.CodeClipboard", true, loader).getField("Companion").get(null)
                assertNotNull(companion.javaClass.getMethod("getSYSTEM").invoke(companion), "$first first")
            }
        }
    }

    private fun classPath() = System.getProperty("java.class.path").split(File.pathSeparator).map { File(it).toURI().toURL() }.toTypedArray()
}
