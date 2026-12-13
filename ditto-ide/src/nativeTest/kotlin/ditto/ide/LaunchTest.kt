package ditto.ide

import kotlin.test.Test
import kotlin.test.assertEquals

/** The JVM program's launcher's .cfg, read as its launcher reads it, for the JVM the native program starts. */
class LaunchTest {
    @Test
    fun theJarsAndOptionsAreTheLaunchersWithItsDirectoriesPutIn() {
        val cfg = """
            [Application]
            app.classpath=${'$'}APPDIR\main.jar
            app.mainclass=a.MainKt
            app.classpath=${'$'}APPDIR\b.jar

            [JavaOptions]
            java-options=-Xmx2g
            java-options=-Dtool=${'$'}APPDIR/tool.exe
            java-options=-Djava.io.tmpdir=${'$'}ROOTDIR/../temp/ditto-ide-native
        """.trimIndent()
        val launch = Launch.read(cfg, app = "D:\\i\\apps\\p\\app", root = "D:\\i\\apps\\p")
        assertEquals(listOf("D:\\i\\apps\\p\\app\\main.jar", "D:\\i\\apps\\p\\app\\b.jar"), launch.classPath)
        assertEquals(listOf("-Xmx2g", "-Dtool=D:\\i\\apps\\p\\app/tool.exe", "-Djava.io.tmpdir=D:\\i\\apps\\p/../temp/ditto-ide-native"), launch.options)
    }
}
