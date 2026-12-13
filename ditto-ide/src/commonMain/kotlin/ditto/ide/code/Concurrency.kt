package ditto.ide.code

import kotlinx.atomicfu.locks.ReentrantLock

/**
 * A thread of its own that runs the work handed to it one piece after another, in order: the views' long-line shaping,
 * reading and wrapping, the TextMate grammars' warm-up and the code themes' loading. It never holds the program open.
 */
internal expect class WorkThread(name: String) {
    /** Runs [work] once what was handed before has run. */
    fun execute(work: () -> Unit)

    /** As [execute]; what it returns can cancel [work] before it starts and wait for it to end. */
    fun submit(work: () -> Unit): Work
}

/** Work handed to a [WorkThread]. */
internal expect class Work {
    /** Keeps the work from starting where it has not yet; work already running runs to its end. */
    fun cancel()

    /** Waits until the work has run, throwing what it threw; a cancelled work throws its cancellation. */
    fun await()
}

/** A map many threads read and fill, each key's value made once ([getOrPut]). */
internal expect class SharedMap<K : Any, V : Any>() {
    operator fun get(key: K): V?

    operator fun set(key: K, value: V)

    /** [key]'s value, made by [make] and kept where it has none; made once however many threads ask at once. */
    fun getOrPut(key: K, make: (K) -> V): V

    fun remove(key: K): V?

    fun clear()
}

/** A set many threads add to and read. */
internal expect class SharedSet<T : Any>() {
    /** Adds [value]; whether it was not there before. */
    fun add(value: T): Boolean

    operator fun contains(value: T): Boolean

    fun remove(value: T): Boolean
}

/** A queue many threads add to and take from, first in first out. */
internal expect class SharedQueue<T : Any>() {
    fun add(value: T)

    /** The first value, taken off; null where there is none. */
    fun poll(): T?
}

/** A lock that hands itself to the threads waiting for it in the order they came (Java's fair ReentrantLock). */
internal expect fun fairLock(): ReentrantLock

/** Lets the calling thread rest for about [nanos] nanoseconds. */
internal expect fun restNanos(nanos: Long)

/** [make] of 0 until [count], made on as many of the machine's cores as it has, in order. */
internal expect fun <T> parallelMap(count: Int, make: (Int) -> T): List<T>

/** This program's process id, as a language server is told it (it ends once this process has). */
internal expect fun ownProcessId(): Long

/**
 * Runs [action] as the program ends, on the JVM (a shutdown hook): a language server asked to exit. Natively nothing:
 * the program's own processes end with it (toolkit.shell.OwnProcesses).
 */
internal expect fun onProgramEnd(action: () -> Unit)
