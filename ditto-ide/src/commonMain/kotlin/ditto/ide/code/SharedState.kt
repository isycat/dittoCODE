package ditto.ide.code

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import ditto.ide.interfaceThread
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.reflect.KProperty

/**
 * A value any thread sets and the interface shows: what composes or draws with it does so again once it has changed.
 *
 * Compose state written from another thread does not promise that. A composition reads state as it stood when the
 * composition began, and Compose tells it only of changes to state some composition has read before. So a value set while
 * the first composition to read it is under way is neither seen nor told of, and that composition keeps the old one for
 * good. Here the value is seen by every thread at once, and its readers are told on the interface's thread, where no
 * composition is under way.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class SharedState<T>(value: T) {
    private val lock = SynchronizedObject()

    @Volatile
    private var held: T = value

    // Counts the changes told. Made in a snapshot of its own, it can be read in those taken before it was made too.
    private val told = Snapshot.withMutableSnapshot { mutableIntStateOf(0) }

    // Whether anything has read the value: until then no one is there to tell. Set before the value is read, and looked
    // at after it is set, so a reader either sees the new value or is told of it.
    @Volatile
    private var watched = false

    // Whether telling is asked for and not yet begun: one telling serves every change before it.
    private val telling = AtomicBoolean(false)

    /** The value now; what composes or draws with it is told once it changes. */
    var value: T
        get() {
            watched = true
            told.intValue
            return held
        }
        set(value) {
            update { value }
        }

    /** Sets the value to what [change] makes of it, one thread at a time, and returns it. */
    fun update(change: (T) -> T): T {
        val made = synchronized(lock) {
            val made = change(held)
            if (made == held) return made
            held = made
            made
        }
        if (watched && telling.compareAndSet(false, true)) {
            interfaceScope.launch {
                telling.store(false)
                told.intValue++
            }
        }
        return made
    }

    operator fun getValue(owner: Any?, property: KProperty<*>): T = value

    operator fun setValue(owner: Any?, property: KProperty<*>, value: T) {
        this.value = value
    }
}

// Made at the first telling: a process without an interface never asks for its thread.
private val interfaceScope by lazy { CoroutineScope(SupervisorJob() + interfaceThread) }
