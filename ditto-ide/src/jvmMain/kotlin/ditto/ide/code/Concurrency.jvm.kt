package ditto.ide.code

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.locks.ReentrantLock

// Java's executor, a daemon thread of normal priority: a safepoint waits for every Java thread, and one below normal
// would hold the program.
internal actual class WorkThread actual constructor(name: String) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, name).apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }

    actual fun execute(work: () -> Unit) = executor.execute(work)

    actual fun submit(work: () -> Unit): Work = Work(executor.submit(work))
}

internal actual class Work(private val future: Future<*>) {
    actual fun cancel() {
        future.cancel(false)
    }

    actual fun await() {
        future.get()
    }
}

internal actual class SharedMap<K : Any, V : Any> actual constructor() {
    private val map = ConcurrentHashMap<K, V>()

    actual operator fun get(key: K): V? = map[key]

    actual operator fun set(key: K, value: V) {
        map[key] = value
    }

    actual fun getOrPut(key: K, make: (K) -> V): V = map.computeIfAbsent(key, make)

    actual fun remove(key: K): V? = map.remove(key)

    actual fun clear() = map.clear()
}

internal actual class SharedSet<T : Any> actual constructor() {
    private val set = ConcurrentHashMap.newKeySet<T>()

    actual fun add(value: T): Boolean = set.add(value)

    actual operator fun contains(value: T): Boolean = value in set

    actual fun remove(value: T): Boolean = set.remove(value)
}

internal actual class SharedQueue<T : Any> actual constructor() {
    private val queue = ConcurrentLinkedQueue<T>()

    actual fun add(value: T) {
        queue.add(value)
    }

    actual fun poll(): T? = queue.poll()
}

internal actual fun fairLock(): ReentrantLock = ReentrantLock(true)

internal actual fun restNanos(nanos: Long) = LockSupport.parkNanos(nanos)

internal actual fun <T> parallelMap(count: Int, make: (Int) -> T): List<T> =
    java.util.stream.IntStream.range(0, count).parallel().mapToObj { make(it) }.toList()

internal actual fun ownProcessId(): Long = ProcessHandle.current().pid()

internal actual fun onProgramEnd(action: () -> Unit) {
    Runtime.getRuntime().addShutdownHook(Thread(action, "ditto-ide-program-end"))
}
