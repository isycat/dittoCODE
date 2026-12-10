package ditto.ide.code

import kotlinx.coroutines.delay

/**
 * Waits for [done], doing [step] between looks (a frame drawn, the interface's queue run), as work that finishes in its
 * own time is waited for (a parse or an analysis off the thread, a wait of the view's on the clock, a file looked at for
 * changes), however long a busy machine makes it. Where it has not after [limitSeconds], it fails naming [what], so a
 * broken view ends a run rather than holding it.
 */
fun waitFor(what: String, limitSeconds: Long = 120, step: () -> Unit, done: () -> Boolean) {
    val end = System.nanoTime() + limitSeconds * 1_000_000_000
    while (!done()) {
        check(System.nanoTime() < end) { "$what: not after $limitSeconds s" }
        Thread.sleep(5)
        step()
    }
}

/**
 * [waitFor] in a coroutine: it suspends between looks, so what runs beside it on its thread (a collector following the
 * editor, an analysis's result coming back) goes on meanwhile.
 */
suspend fun awaitThat(what: String, limitSeconds: Long = 120, step: () -> Unit = {}, done: () -> Boolean) {
    val end = System.nanoTime() + limitSeconds * 1_000_000_000
    while (!done()) {
        check(System.nanoTime() < end) { "$what: not after $limitSeconds s" }
        step()
        delay(5)
    }
}
