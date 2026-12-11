package ditto.ide.app

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A run of the IDE ended outright (killed, out of memory) is shown as its crash as the IDE next opens; a run off the screen
 * is a check's, never the person's, and leaves nothing in the person's crash reports however it ends: a check that starts the
 * installed program off the screen and stops it outright (as an install's warm run does) showed as their crash.
 */
class IdeCrashReportsTest {
    private val apps = Files.createTempDirectory("ditto-ide-crash-reports")

    @AfterTest
    fun cleanUp() {
        apps.toFile().deleteRecursively()
    }

    /** Runs [CrashReportsRun] in a process of its own, with [apps] as its install's apps directory; returns its output. */
    private fun run(vararg args: String): String {
        val java = ProcessHandle.current().info().command().get()
        val process = ProcessBuilder(
            java, "--enable-native-access=ALL-UNNAMED", "-cp", System.getProperty("java.class.path"),
            "-Ddittocode.apps=$apps", "-Ddittocode.preferences.home=${apps.resolve("home")}",
            CrashReportsRun::class.java.name, *args,
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(60, TimeUnit.SECONDS)) { "the run did not end: $output" }
        return output
    }

    private val crashes: Path get() = apps.resolve("crashes")

    @Test
    fun aRunEndedOutrightIsReportedAsTheNextRunOpens() {
        run("ended outright")
        val next = run("next")
        assertTrue(next.lines().any { it.startsWith("gathered 1 the process ended without running its shutdown") }, next)
    }

    @Test
    fun aRunOffTheScreenEndedOutrightLeavesNothingInTheCrashReports() {
        run("ended outright", "--off-screen")
        assertTrue(!Files.exists(crashes) || Files.list(crashes).use { it.count() } == 0L, "off the screen, the run left ${crashes.toFile().walk().toList()}")
        val next = run("next")
        assertTrue(next.lines().any { it == "gathered 0" }, next)
    }
}

/**
 * A run of the IDE's start as far as its crash reports, in a process of its own: `ended outright [args]` starts them as
 * the IDE given [args] does, then ends the process as a kill does, without its shutdown; `next` starts them as the next
 * launch does and prints what it gathered (`gathered <count> <first summary>`), then ends well.
 */
object CrashReportsRun {
    @JvmStatic
    fun main(args: Array<String>) {
        toolkit.files.Product.start("dittocode", "isycat")
        when (args.first()) {
            "ended outright" -> {
                startCrashReports(args.drop(1).toTypedArray())
                Runtime.getRuntime().halt(1)
            }
            "next" -> {
                startCrashReports(emptyArray())
                val gathered = toolkit.crash.Crashes.gathered()
                println("gathered ${gathered.size}" + gathered.firstOrNull()?.let { " ${it.summary}" }.orEmpty())
                toolkit.crash.Crashes.ended()
            }
        }
    }
}
