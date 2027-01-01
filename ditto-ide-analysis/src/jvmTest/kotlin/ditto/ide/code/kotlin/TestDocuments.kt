package ditto.ide.code.kotlin

import java.util.concurrent.atomic.AtomicLong

/** Ids of the documents tests have analysed, as an editor gives each of its own. */
internal object TestDocuments {
    private val last = AtomicLong()

    fun next(): Long = last.incrementAndGet()
}
