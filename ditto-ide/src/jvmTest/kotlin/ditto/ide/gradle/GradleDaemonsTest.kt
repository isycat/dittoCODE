package ditto.ide.gradle

import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Alone: stopping the daemons stops every daemon this process started, those of a Gradle test running beside it too. */
@org.junit.jupiter.api.parallel.Isolated
class GradleDaemonsTest {
    /**
     * The daemon a read started stops as the IDE ends ([GradleBuilds.stopDaemons]); one the person started (here a
     * build run from a terminal, its daemon with another heap than the read's build asks for, which a read would
     * otherwise use) keeps running.
     */
    @Test
    fun theDaemonsTheReadsStartedStopAsTheIdeEndsAndThePersonsKeepRunning() {
        val dir = Files.createTempDirectory("ditto-gradle-daemons")
        val wrapper = java.nio.file.Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText()
        fun build(name: String, options: String): java.nio.file.Path = dir.resolve(name).also { root ->
            root.resolve("gradle/wrapper").createDirectories().resolve("gradle-wrapper.properties").writeText(wrapper)
            // Idle expiry must outlast the other build and both stop assertions. Otherwise an idle exit can
            // impersonate an IDE stop or kill the terminal daemon before we check that it survived.
            root.resolve("gradle.properties").writeText("org.gradle.daemon.idletimeout=120000\norg.gradle.jvmargs=$options\n")
            root.resolve("settings.gradle.kts").writeText("rootProject.name = \"$name\"\njava.io.File(settingsDir, \"daemon.pid\").writeText(ProcessHandle.current().pid().toString())\n")
        }
        fun daemonOf(root: java.nio.file.Path): ProcessHandle = ProcessHandle.of(root.resolve("daemon.pid").toFile().readText().trim().toLong()).orElseThrow()
        val persons = build("persons", "-Xmx320m")
        val ides = build("ides", "-Xmx256m")
        var person: ProcessHandle? = null
        try {
            // Started from a terminal: the repository's own wrapper, in a process of its own (the Tooling API stops
            // every daemon its own process started).
            val repository = java.nio.file.Path.of(System.getProperty("user.dir")).parent
            val gradlew = repository.resolve(if (System.getProperty("os.name").startsWith("Windows")) "gradlew.bat" else "gradlew").toString()
            val terminal = ProcessBuilder(gradlew, "-q", "-p", persons.toString(), "help").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            assertEquals(0, terminal.waitFor(), "the person's build ran")
            person = daemonOf(persons)
            GradleSync.read(ides, org.gradle.tooling.GradleConnector.newCancellationTokenSource())
            val ide = daemonOf(ides)
            assertTrue(ide.pid() != person.pid(), "the read started its own daemon")
            GradleBuilds.stopDaemons()
            val until = System.nanoTime() + 30_000_000_000L
            while (ide.isAlive && System.nanoTime() < until) Thread.sleep(100)
            assertTrue(!ide.isAlive, "the read's daemon stopped")
            assertTrue(person.isAlive, "the person's daemon keeps running")
            // A host that closed a project reads the next one: a read starts a daemon again, which stops as before.
            GradleSync.read(ides, org.gradle.tooling.GradleConnector.newCancellationTokenSource())
            val again = daemonOf(ides)
            assertTrue(again.isAlive && again.pid() != ide.pid(), "a read after the stop starts a daemon again")
            GradleBuilds.stopDaemons()
            val until2 = System.nanoTime() + 30_000_000_000L
            while (again.isAlive && System.nanoTime() < until2) Thread.sleep(100)
            assertTrue(!again.isAlive, "it stops too")
        } finally {
            person?.destroy()
            dir.toFile().deleteRecursively()
        }
    }
}
