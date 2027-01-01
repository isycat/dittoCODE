package ditto.ide.code.kotlin

import toolkit.files.FilePath

/** The Kotlin standard library the IDE runs with, which Kotlin is analysed against by default, and whose names are words. */
object KotlinStandardLibrary {
    private val JAR = Regex("""kotlin-stdlib(-jdk\d+)?-\d.*\.jar""")

    /** Its jars among [classPath], a JVM's class path. */
    fun of(classPath: List<String>): List<String> = classPath.filter { FilePath.of(it).name.matches(JAR) }
}
