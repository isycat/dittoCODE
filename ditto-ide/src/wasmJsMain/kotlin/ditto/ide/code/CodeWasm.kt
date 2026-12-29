package ditto.ide.code

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.dom.domEventOrNull
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.utf16CodePoint
import kotlinx.atomicfu.locks.ReentrantLock
import kotlin.time.TimeSource

private val started = TimeSource.Monotonic.markNow()

internal actual val KeyEvent.millis: Long get() = started.elapsedNow().inWholeMilliseconds
internal actual val KeyEvent.altGraph: Boolean get() = false
internal actual val typesOnKeyDown: Boolean = true

/** The browser names a key by the character it types, and by a word (`F12`, `Dead`) where it types none. */
@OptIn(ExperimentalComposeUiApi::class)
actual val KeyEvent.typedCodePoint: Int
    get() {
        val name = (domEventOrNull ?: return utf16CodePoint).key
        return when {
            name.length == 1 -> name[0].code
            // One character past the 16-bit ones, as an emoji.
            name.length == 2 && name[0].isHighSurrogate() && name[1].isLowSurrogate() ->
                0x10000 + ((name[0].code - 0xD800) shl 10) + (name[1].code - 0xDC00)
            else -> 0
        }
    }

internal actual fun warn(message: String) = println("ditto.ide: $message")
internal actual fun installSystemSpelling() = Unit
internal actual val shaperUsesUtf8: Boolean = true
actual val MatchGroup.span: IntRange get() = range

internal actual fun maxHeapBytes(): Long = Long.MAX_VALUE
actual val startsPrograms: Boolean get() = false

internal actual class WorkThread actual constructor(name: String) {
    actual fun execute(work: () -> Unit) {
        work()
    }

    actual fun submit(work: () -> Unit): Work {
        val failure = try {
            work()
            null
        } catch (t: Throwable) {
            t
        }
        return Work(failure)
    }
}

internal actual class Work(private val failure: Throwable?) {
    actual fun cancel() = Unit
    actual fun await() {
        failure?.let { throw it }
    }
}

actual class SharedMap<K : Any, V : Any> actual constructor() {
    private val map = HashMap<K, V>()
    actual operator fun get(key: K): V? = map[key]
    actual operator fun set(key: K, value: V) {
        map[key] = value
    }
    actual fun getOrPut(key: K, make: (K) -> V): V = map.getOrPut(key) { make(key) }
    actual fun remove(key: K): V? = map.remove(key)
    actual fun clear() = map.clear()
}

internal actual class SharedSet<T : Any> actual constructor() {
    private val set = HashSet<T>()
    actual fun add(value: T): Boolean = set.add(value)
    actual operator fun contains(value: T): Boolean = value in set
    actual fun remove(value: T): Boolean = set.remove(value)
}

internal actual class SharedQueue<T : Any> actual constructor() {
    private val queue = ArrayDeque<T>()
    actual fun add(value: T) {
        queue.addLast(value)
    }
    actual fun poll(): T? = queue.removeFirstOrNull()
}

internal actual fun fairLock(): ReentrantLock = ReentrantLock()
internal actual fun restNanos(nanos: Long) = Unit
actual fun <T> parallelMap(count: Int, make: (Int) -> T): List<T> = List(count, make)
actual fun ownProcessId(): Long = 1L
actual fun onProgramEnd(action: () -> Unit) = Unit
