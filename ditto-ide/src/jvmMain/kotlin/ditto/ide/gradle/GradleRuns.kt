package ditto.ide.gradle

import org.gradle.tooling.CancellationTokenSource
import org.gradle.tooling.GradleConnector
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * What runs Gradle for [GradleBuilds]: Gradle's Tooling API, which loads each build's own Gradle as it runs and so only
 * works in Java ([GradleTooling]). Where the analysis is no Java program, a Java beside it is asked. The calls wait.
 */
interface GradleRuns {
    /** [root]'s model; throws where Gradle fails ([GradleRunFailure]), or the read is not [wanted] as it begins. */
    fun read(root: Path, wanted: () -> Boolean): GradleModel

    /** Runs [tasks] of [root], as a terminal at it runs them; throws as [read] does. */
    fun make(root: Path, tasks: List<String>, wanted: () -> Boolean)

    /** Whether a daemon that read [root] still waits for its next read, as far as is known here. */
    fun waits(root: Path): Boolean

    /** A person has had a build's files open, or changed them: its next read is likely near. */
    fun edited()

    /** Lets go of what the runs hold, once none was made for as long as a daemon waits. */
    fun freeIdle()

    /** Stops the daemons the runs started. */
    fun stopDaemons()
}

/** A Gradle run that failed: why, and the scripts' classpaths Gradle gave all the same ([scripts]), empty where it gave none. */
open class GradleRunFailure(message: String, cause: Throwable? = null, val scripts: List<GradleModel.Script> = emptyList()) : Exception(message, cause)

/** Gradle run through its Tooling API ([GradleSync]), each run stopped where it takes longer than [MINUTES]: none holds the others up for good. */
object GradleTooling : GradleRuns {
    private const val MINUTES = 15L

    private val timer = Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "ditto Gradle time limit").apply { isDaemon = true } }

    private fun <T> limited(run: (CancellationTokenSource) -> T): T {
        val cancel = GradleConnector.newCancellationTokenSource()
        val stop = timer.schedule({ cancel.cancel() }, MINUTES, TimeUnit.MINUTES)
        return try {
            run(cancel)
        } finally {
            stop.cancel(false)
        }
    }

    override fun read(root: Path, wanted: () -> Boolean): GradleModel = limited { GradleSync.read(root, it, wanted) }

    override fun make(root: Path, tasks: List<String>, wanted: () -> Boolean) = limited { GradleSync.make(root, tasks, it, wanted) }

    override fun waits(root: Path): Boolean = GradleSync.waits(root)

    override fun edited() {
        GradleSync.edited = true
    }

    override fun freeIdle() = GradleSync.freeIdle()

    override fun stopDaemons() = GradleSync.stopDaemons()
}
