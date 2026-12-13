package ditto.ide.code

import kotlinx.atomicfu.locks.ReentrantLock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.reentrantLock
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import platform.posix.usleep

// A coroutine dispatcher on a thread of its own; work it was handed runs in order.
@OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
internal actual class WorkThread actual constructor(name: String) {
    private val scope = CoroutineScope(SupervisorJob() + newSingleThreadContext(name))

    actual fun execute(work: () -> Unit) {
        scope.launch { work() }
    }

    actual fun submit(work: () -> Unit): Work = Work(scope.async { work() })
}

internal actual class Work(private val job: Deferred<Unit>) {
    actual fun cancel() = job.cancel()

    actual fun await() = runBlocking { job.await() }
}

internal actual class SharedMap<K : Any, V : Any> actual constructor() : SynchronizedObject() {
    private val map = HashMap<K, V>()

    actual operator fun get(key: K): V? = synchronized(this) { map[key] }

    actual operator fun set(key: K, value: V) = synchronized(this) { map[key] = value }

    actual fun getOrPut(key: K, make: (K) -> V): V = synchronized(this) { map.getOrPut(key) { make(key) } }

    actual fun remove(key: K): V? = synchronized(this) { map.remove(key) }

    actual fun clear() = synchronized(this) { map.clear() }
}

internal actual class SharedSet<T : Any> actual constructor() : SynchronizedObject() {
    private val set = HashSet<T>()

    actual fun add(value: T): Boolean = synchronized(this) { set.add(value) }

    actual operator fun contains(value: T): Boolean = synchronized(this) { value in set }

    actual fun remove(value: T): Boolean = synchronized(this) { set.remove(value) }
}

internal actual class SharedQueue<T : Any> actual constructor() : SynchronizedObject() {
    private val queue = ArrayDeque<T>()

    actual fun add(value: T) = synchronized(this) { queue.addLast(value) }

    actual fun poll(): T? = synchronized(this) { queue.removeFirstOrNull() }
}

// Kotlin/Native's lock (atomicfu's) has no fairness to choose: it is a lock of the system's.
internal actual fun fairLock(): ReentrantLock = reentrantLock()

internal actual fun restNanos(nanos: Long) {
    usleep((nanos / 1000).coerceIn(1, UInt.MAX_VALUE.toLong()).toUInt())
}

internal actual fun <T> parallelMap(count: Int, make: (Int) -> T): List<T> = when (count) {
    0 -> emptyList()
    1 -> listOf(make(0))
    else -> runBlocking { List(count) { i -> async(Dispatchers.Default) { make(i) } }.awaitAll() }
}

internal actual fun ownProcessId(): Long = toolkit.shell.Processes.own

internal actual fun onProgramEnd(action: () -> Unit) {}
