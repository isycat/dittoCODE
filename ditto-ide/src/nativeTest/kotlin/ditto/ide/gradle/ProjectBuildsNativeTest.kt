package ditto.ide.gradle

import kotlinx.coroutines.runBlocking
import toolkit.files.systemFiles
import kotlin.test.Test
import kotlin.test.assertEquals

/** A build found natively as Gradle finds one, without reading it: a settings script at or above, or a buildSrc beside one. */
class ProjectBuildsNativeTest {
    @Test
    fun aBuildIsFoundByItsSettingsScript() = runBlocking {
        val dir = systemFiles.temporaryDirectory("builds")
        val code = dir.resolve("app").resolve("src")
        val buildSrc = dir.resolve("buildSrc")
        try {
            systemFiles.makeDirectories(code)
            systemFiles.makeDirectories(buildSrc)
            assertEquals(listOf(false, false), listOf(ProjectBuilds.inBuild(code), ProjectBuilds.inBuild(buildSrc)))
            systemFiles.write(dir.resolve("settings.gradle.kts"), "rootProject.name = \"a\"\n".encodeToByteArray())
            assertEquals(listOf(true, true, true), listOf(ProjectBuilds.inBuild(code), ProjectBuilds.inBuild(buildSrc), ProjectBuilds.inBuild(dir)))
        } finally {
            systemFiles.delete(dir.resolve("settings.gradle.kts"))
            for (d in listOf(code, code.parent!!, buildSrc, dir)) systemFiles.delete(d)
        }
    }
}
