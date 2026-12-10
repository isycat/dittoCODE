package ditto.ide

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking

/**
 * Holds start work a native program's first picture does not need until its first window has drawn, as the host's
 * toolkit.ui.FirstPicture holds it on the JVM: a program that [hold]s calls [drawn] once that window's first frame is drawn.
 */
object FirstPicture {
    private val shown = CompletableDeferred<Unit>()

    @Volatile
    private var held = false

    /** Holds what waits for the first picture until [drawn], from the program's start. */
    fun hold() {
        held = true
    }

    /** The first window's first frame is drawn: what waits goes ahead. */
    fun drawn() {
        shown.complete(Unit)
    }

    internal fun await() {
        if (held && !shown.isCompleted) runBlocking { shown.await() }
    }
}

internal actual fun awaitFirstPicture() = FirstPicture.await()
