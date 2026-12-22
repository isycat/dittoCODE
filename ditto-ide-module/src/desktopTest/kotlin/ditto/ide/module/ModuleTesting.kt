package ditto.ide.module

import com.isycat.editormodule.host.HostPlatform
import ditto.ide.Disk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import toolkit.files.FilePath
import toolkit.files.Preferences
import toolkit.files.Product
import toolkit.files.systemFiles
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A directory of a test's own, which it deletes as it ends ([delete]). */
internal class Scratch(name: String) {
    init {
        // As the program's main does, before anything reads the person's directory.
        Product.start("dittocode", "isycat")
    }

    val dir: FilePath = runBlocking { systemFiles.temporaryDirectory(name) }

    /** The file at [path] in it, holding [text], its directories made. */
    fun file(path: String, text: String = ""): FilePath = dir.resolve(path).also {
        Disk.createDirectories(it.parent!!)
        Disk.write(it, text)
    }

    fun directory(path: String): FilePath = dir.resolve(path).also { Disk.createDirectories(it) }

    /** Every directory in it, itself first. */
    fun directories(of: FilePath = dir): List<FilePath> = listOf(of) + Disk.list(of).filter { Disk.isDirectory(it) }.flatMap { directories(it) }

    fun delete() = Disk.deleteTree(dir)
}

/** The host's own platform for this target, its work done on the calling thread. */
internal expect fun testPlatform(): HostPlatform

/** Preferences kept in [directory]. */
internal expect fun testPreferences(directory: FilePath): Preferences

/** Has what waits for the interface's thread run, where that is the thread the tests are on. */
internal expect fun interfaceRuns()

/** What [work] gives, begun on this thread, which the interface's work it waits for may need meanwhile ([interfaceRuns]). */
internal fun <T> awaited(work: suspend () -> T): T {
    val result = CoroutineScope(Dispatchers.Unconfined).async { withTimeout(60.seconds) { work() } }
    while (!result.isCompleted) {
        interfaceRuns()
        runBlocking { delay(1.milliseconds) }
    }
    return runBlocking { result.await() }
}
