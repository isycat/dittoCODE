package ditto.ide.gradle

import java.io.File
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GradleSyncTest {
    /**
     * A build with no wrapper, in or above it, is read with the Gradle a terminal at it runs (`gradle` on the PATH,
     * through its link); one with a wrapper with the wrapper's (the nearest above, for a build inside another's
     * directory), and one with neither with the Tooling API's own.
     */
    @Test
    fun aBuildWithoutAWrapperIsReadWithTheGradleOnThePath() {
        val dir = Files.createTempDirectory("gradle-sync")
        try {
            val windows = System.getProperty("os.name").startsWith("Windows")
            val home = dir.resolve("gradle-9.4.0").also { it.resolve("lib").createDirectories() }
            val launcher = home.resolve("bin").createDirectories().resolve(if (windows) "gradle.bat" else "gradle").also { it.writeText("") }
            // Not an installation: a script named gradle with no lib beside its bin, ahead on the PATH.
            val other = dir.resolve("tools/bin").createDirectories().also { it.resolve(if (windows) "gradle.bat" else "gradle").writeText("") }
            val onPath = dir.resolve("links").createDirectories()
            val path = if (windows) launcher.parent else Files.createSymbolicLink(onPath.resolve("gradle"), launcher).parent
            val build = dir.resolve("build").createDirectories()
            val environment = mapOf("PATH" to listOf(dir.resolve("missing"), other, path).joinToString(File.pathSeparator))
            assertEquals(home.toRealPath().toFile(), GradleSync.terminalGradle(build, environment))
            assertNull(GradleSync.terminalGradle(build, mapOf("PATH" to other.toString())), "no installation on the PATH")
            // A build inside a directory with a wrapper (an example, an included build) runs on that wrapper's Gradle.
            val nested = build.resolve("examples/game").createDirectories()
            build.resolve("gradle/wrapper").createDirectories().resolve("gradle-wrapper.properties").writeText("distributionUrl=https\\://services.gradle.org/distributions/gradle-9.4.0-bin.zip\n")
            assertNull(GradleSync.terminalGradle(build, environment), "a wrapper's build runs its wrapper's Gradle")
            assertNull(GradleSync.terminalGradle(nested, environment), "a build under a wrapper runs that wrapper's Gradle")
            assertEquals(build, GradleSync.wrapperAbove(nested))
            assertEquals(java.net.URI("https://services.gradle.org/distributions/gradle-9.4.0-bin.zip"), GradleSync.wrapperDistribution(build))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
