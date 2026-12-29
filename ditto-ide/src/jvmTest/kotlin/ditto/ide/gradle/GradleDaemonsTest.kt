package ditto.ide.gradle

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.ProjectFindState
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Gradle daemons the IDE's reads start, beside the person's. Alone: stopping the daemons stops every daemon this
 * process started, those of a Gradle test running beside it too.
 */
@org.junit.jupiter.api.parallel.Isolated
class GradleDaemonsTest {
    private val dir = Files.createTempDirectory("ditto-gradle-daemons").toRealPath()
    private val persons = ArrayList<ProcessHandle>()

    @org.junit.jupiter.api.AfterEach
    fun cleanUp() {
        GradleBuilds.reads = false
        GradleBuilds.stopDaemons()
        persons.forEach { it.destroy() }
        dir.toFile().deleteRecursively()
    }

    /** A build that says which daemon configured it last. Idle expiry must outlast the test: an idle exit would pass for a stop. */
    private fun build(): Path = dir.resolve("game").also { root ->
        val wrapper = Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText()
        root.resolve("gradle/wrapper").createDirectories().resolve("gradle-wrapper.properties").writeText(wrapper)
        root.resolve("gradle.properties").writeText("org.gradle.daemon.idletimeout=120000\norg.gradle.jvmargs=-Xmx256m\n")
        root.resolve("settings.gradle.kts").writeText("rootProject.name = \"game\"\njava.io.File(settingsDir, \"daemon.pid\").writeText(ProcessHandle.current().pid().toString())\n")
        root.resolve("build.gradle.kts").writeText("tasks.register(\"slow\") { doLast { file(\"slow.begun\").writeText(\"\"); Thread.sleep(4_000) } }\n")
    }

    private fun daemonOf(root: Path): ProcessHandle = ProcessHandle.of(root.resolve("daemon.pid").toFile().readText().trim().toLong()).orElseThrow()

    private fun read(root: Path): ProcessHandle {
        GradleSync.read(root, org.gradle.tooling.GradleConnector.newCancellationTokenSource())
        return daemonOf(root)
    }

    /** Runs [task] of [root] from a terminal: the repository's own wrapper, in a process of its own. */
    private fun terminal(root: Path, task: String): Process {
        val repository = Path.of(System.getProperty("user.dir")).parent
        val gradlew = repository.resolve(if (System.getProperty("os.name").startsWith("Windows")) "gradlew.bat" else "gradlew").toString()
        return ProcessBuilder(gradlew, "-q", "-p", root.toString(), task).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000L
        while (!done()) {
            assertTrue(System.nanoTime() < end, what)
            Thread.sleep(100)
        }
    }

    /**
     * A terminal's build of the same project, asking for the same Java and heap, is never given the daemon a read started,
     * idle beside it, nor a read the terminal's: so stopping the reads' daemon ([GradleBuilds.stopDaemons]) leaves the
     * terminal's running, in the middle of a build too. A read after starts a daemon again, which stops as before.
     */
    @Test
    fun noOtherBuildIsGivenTheReadsDaemonWhichAloneStops() {
        val root = build()
        val ours = read(root)
        assertEquals(0, terminal(root, "help").waitFor(), "the terminal's build ran")
        val person = daemonOf(root).also(persons::add)
        assertTrue(person.pid() != ours.pid(), "the terminal's build has a daemon of its own, the read's idle beside it")
        assertEquals(ours.pid(), read(root).pid(), "a read uses the reads' daemon, the terminal's idle beside it")
        val building = terminal(root, "slow")
        until("the terminal's build is at work") { Files.exists(root.resolve("slow.begun")) }
        assertEquals(person.pid(), daemonOf(root).pid())
        GradleBuilds.stopDaemons()
        until("the reads' daemon stopped") { !ours.isAlive }
        assertEquals(0, building.waitFor(), "the terminal's build ended well")
        assertTrue(person.isAlive, "the terminal's daemon keeps running")
        val again = read(root)
        assertTrue(again.isAlive && again.pid() != ours.pid() && again.pid() != person.pid(), "a read after the stop starts a daemon again")
        GradleBuilds.stopDaemons()
        until("it stops too") { !again.isAlive }
    }

    /**
     * Gradle's classes, and the files they are read from, are let go of once the daemon a read started has ended by
     * itself or was stopped, not while it still waits for the next read; the next read loads them again.
     */
    @Test
    fun gradlesClassesAreFreedWithItsDaemon() {
        val root = build()
        GradleSync.stopDaemons()
        // The Gradle that runs the test has some open.
        val before = openGradleFiles()
        val ours = read(root)
        GradleSync.freeIdle()
        assertTrue(GradleSync.loaded && ours.isAlive, "the daemon waits for the next read")
        // The build's own idle time is two minutes.
        GradleSync.freeIdle(System.nanoTime() + 119_000_000_000L)
        assertTrue(GradleSync.loaded && ours.isAlive, "it still waits")
        GradleSync.freeIdle(System.nanoTime() + 121_000_000_000L)
        assertTrue(!GradleSync.loaded)
        assertEquals(before, openGradleFiles())
        until("what was left of the daemon stopped") { !ours.isAlive }
        val again = read(root)
        assertTrue(GradleSync.loaded && again.isAlive)
        GradleSync.stopDaemons()
        assertTrue(!GradleSync.loaded)
        assertEquals(before, openGradleFiles())
        until("it stopped") { !again.isAlive }
    }

    /** A daemon waits a minute for the next read, ten once a build was edited, and as long as a build itself says. */
    @Test
    fun theDaemonWaitsLongerOnceABuildIsEdited() {
        val root = dir.resolve("plain").createDirectories()
        val edited = GradleSync.edited
        try {
            GradleSync.edited = false
            assertEquals(60_000, GradleSync.idleMillis(root))
            GradleSync.edited = true
            assertEquals(600_000, GradleSync.idleMillis(root))
            assertEquals(120_000, GradleSync.idleMillis(build()))
        } finally {
            GradleSync.edited = edited
        }
    }

    /** A build file shown has a daemon started and warmed by a read, where none waits, so the first change is read as quickly as the next. */
    @Test
    fun aBuildFileShownStartsTheDaemonItsNextReadUses() {
        val root = build()
        val edited = GradleSync.edited
        try {
            GradleBuilds.reads = true
            val script = root.resolve("build.gradle.kts")
            GradleBuilds.buildOf(script)
            assertTrue(GradleBuilds.awaitIdle(120_000), "the build is read")
            val first = daemonOf(root)
            GradleBuilds.stopDaemons()
            until("it stopped") { !first.isAlive }
            GradleBuilds.shown(script)
            assertTrue(GradleBuilds.awaitIdle(120_000))
            val warm = daemonOf(root)
            assertTrue(warm.isAlive && warm.pid() != first.pid(), "a daemon waits as the file is shown")
            root.resolve("daemon.pid").toFile().delete()
            GradleBuilds.shown(script)
            assertTrue(GradleBuilds.awaitIdle(120_000))
            assertTrue(!Files.exists(root.resolve("daemon.pid")), "where one waits, nothing is run")
            script.toFile().appendText("// changed\n")
            GradleBuilds.checkNow()
            assertTrue(GradleBuilds.awaitIdle(120_000))
            assertEquals(warm.pid(), daemonOf(root).pid(), "the change is read by it")
            // The first file of its build to open, whose kept model is not read yet.
            GradleBuilds.stopDaemons()
            until("it stopped too") { !warm.isAlive }
            GradleBuilds.forget()
            root.resolve("daemon.pid").toFile().delete()
            val read = java.util.concurrent.CountDownLatch(1)
            val syncs = GradleBuilds.syncs.get()
            GradleBuilds.keptReader.execute { read.await() }
            GradleBuilds.shown(script)
            GradleBuilds.checkNow()
            read.countDown()
            until("a daemon is started for it") { GradleBuilds.checkNow(); Files.exists(root.resolve("daemon.pid")) }
            assertEquals(syncs, GradleBuilds.syncs.get(), "its kept model being current, only to be ready")
            // Beside Gradle making files, none is started: that would be a second one.
            assertTrue(GradleBuilds.awaitIdle(120_000))
            val third = daemonOf(root)
            GradleBuilds.stopDaemons()
            until("it stopped as well") { !third.isAlive }
            root.resolve("daemon.pid").toFile().delete()
            val build = GradleBuilds.buildOf(script)!!
            build.makes.incrementAndGet()
            try {
                GradleBuilds.shown(script)
                GradleBuilds.checkNow()
                assertTrue(!Files.exists(root.resolve("daemon.pid")), "none is started beside Gradle making files")
            } finally {
                build.makes.decrementAndGet()
            }
            GradleBuilds.checkNow()
            assertTrue(Files.exists(root.resolve("daemon.pid")), "one is, once that is done and none waits")
            // A daemon that only made files is not warm for a read yet, and is the one it is warmed in.
            val fourth = daemonOf(root)
            GradleBuilds.stopDaemons()
            until("the fourth stopped") { !fourth.isAlive }
            GradleSync.make(root, listOf("help"), org.gradle.tooling.GradleConnector.newCancellationTokenSource())
            val maker = daemonOf(root)
            root.resolve("daemon.pid").toFile().delete()
            GradleBuilds.shown(script)
            assertTrue(GradleBuilds.awaitIdle(120_000))
            assertEquals(maker.pid(), daemonOf(root).pid(), "it is read in the daemon that made the files")
        } finally {
            GradleSync.edited = edited
            GradleBuilds.forget()
        }
    }

    @Test
    fun buildFilesAreKnownByName() {
        for (name in listOf("build.gradle.kts", "settings.gradle", "gradle.properties", "libs.versions.toml")) assertTrue(isBuildFile(name), name)
        for (name in listOf("Main.kt", "main.kts", "Cargo.toml", "local.properties")) assertTrue(!isBuildFile(name), name)
    }

    /**
     * The reads' daemon gives its heap back as it waits, with the heap its build asks for, and the build's own arguments
     * come last, so they win; one that names none keeps Gradle's own.
     */
    @Test
    fun theDaemonIsToldToGiveItsHeapBack() {
        assertEquals(emptyList(), GradleSync.givingBack(null))
        val given = GradleSync.givingBack("-Xmx256m -XX:MaxHeapFreeRatio=50").single()
        assertTrue(given.startsWith("-Dorg.gradle.jvmargs=") && given.endsWith(" -Xmx256m -XX:MaxHeapFreeRatio=50"), given)
        val root = build()
        root.resolve("build.gradle.kts").toFile().appendText(
            "java.io.File(projectDir, \"daemon.args\").writeText(java.lang.management.ManagementFactory.getRuntimeMXBean().inputArguments.joinToString(\"\\n\"))\n",
        )
        val ours = read(root)
        val arguments = root.resolve("daemon.args").toFile().readLines()
        assertTrue("-Xmx256m" in arguments && arguments.any { it.startsWith("-XX:G1PeriodicGCInterval=") }, arguments.joinToString(" "))
        assertEquals(ours.pid(), read(root).pid(), "the next read uses the same daemon")
        GradleBuilds.stopDaemons()
        until("it stops") { !ours.isAlive }
    }

    /** The files of a Gradle distribution this process has open, where the system says (Linux). */
    private fun openGradleFiles(): Set<String> = java.io.File("/proc/self/fd").listFiles().orEmpty()
        .mapNotNull { runCatching { Files.readSymbolicLink(it.toPath()).toString() }.getOrNull() }
        .filter { "/wrapper/dists/" in it && it.endsWith(".jar") }.toSet()

    /** The reads' daemon stops as a host closes the last of its documents, without the host asking, and none is started after. */
    @Test
    fun theDaemonStopsAsTheLastDocumentsClose() {
        val root = build()
        val first = documents(dir)
        val second = documents(dir)
        GradleBuilds.reads = true
        val code = root.resolve("src/Main.kt")
        GradleBuilds.buildOf(code)
        assertTrue(GradleBuilds.awaitIdle(300_000), "the build is read")
        assertEquals(null, GradleBuilds.buildOf(code)?.failure)
        val ours = daemonOf(root)
        first.close()
        first.close()
        Thread.sleep(1_000)
        assertTrue(ours.isAlive, "other documents are open")
        val reads = GradleBuilds.syncs.get()
        second.close()
        until("the daemon stopped with the last documents") { !ours.isAlive }
        // A build file changed with the project closed is nobody's to read.
        root.resolve("build.gradle.kts").toFile().appendText("// changed\n")
        GradleBuilds.checkNow()
        assertEquals(reads, GradleBuilds.syncs.get(), "nothing is read after")
    }

    /**
     * A program that closes its documents and ends at once, in a process of its own: its daemon ends, though nobody is left
     * to wait for it, and the terminal's daemon of the same project keeps running.
     */
    @Test
    fun theDaemonEndsWithItsProgramAndTheTerminalsStays() {
        val root = build()
        assertEquals(0, terminal(root, "help").waitFor(), "the terminal's build ran")
        val person = daemonOf(root).also(persons::add)
        // In a file: the class path is longer than a command line may be on Windows.
        val arguments = dir.resolve("arguments").also { file ->
            fun quoted(text: String) = "\"" + text.replace("\\", "\\\\") + "\""
            file.writeText(listOf("-cp", quoted(System.getProperty("java.class.path")), ReadingProgram::class.java.name, quoted(root.toString())).joinToString("\n"))
        }
        val output = dir.resolve("program.txt").toFile()
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val program = ProcessBuilder(java, "@$arguments").redirectErrorStream(true).redirectOutput(output).start()
        assertTrue(program.waitFor(300, TimeUnit.SECONDS), "the program ended")
        assertEquals(0, program.exitValue(), output.readText())
        val ours = root.resolve("ours.pid").toFile().readText().toLong()
        assertTrue(ours != person.pid(), "the program's daemon is its own")
        until("the program's daemon ended with it") { !ProcessHandle.of(ours).map { it.isAlive }.orElse(false) }
        assertTrue(person.isAlive, "the terminal's daemon keeps running")
        assertEquals(0, terminal(root, "help").waitFor(), "and builds")
        assertEquals(person.pid(), daemonOf(root).pid(), "in the same daemon")
    }
}

private fun documents(dir: Path) = CodeDocuments(object : CodeHost {
    override val root: FilePath get() = dir.filePath
    override val sourceDirectory: FilePath? get() = null
    override val log: CodeLog = object : CodeLog {
        override fun info(message: String) = Unit
        override fun warning(message: String) = Unit
        override fun error(message: String, failure: Throwable?) = Unit
    }
    override fun show(document: CodeDocument) = Unit
    override val projectFind: ProjectFindState = ProjectFindState({ dir.filePath }, { emptyMap() }, { null })
})

/** A program that has a build read as it shows a file of it, notes the daemon's process, closes its documents and ends at once. */
internal object ReadingProgram {
    @JvmStatic
    fun main(arguments: Array<String>) {
        val root = Path.of(arguments.single())
        val documents = documents(root)
        GradleBuilds.reads = true
        val code = root.resolve("src/Main.kt")
        GradleBuilds.buildOf(code)
        check(GradleBuilds.awaitIdle(240_000)) { "the build is not read" }
        GradleBuilds.buildOf(code)?.failure?.let { error("the build is not read: $it") }
        val pid = root.resolve("daemon.pid").toFile().readText().trim()
        check(ProcessHandle.of(pid.toLong()).orElseThrow().isAlive)
        root.resolve("ours.pid").writeText(pid)
        documents.close()
        kotlin.system.exitProcess(0)
    }
}
