@file:OptIn(kotlin.native.concurrent.ObsoleteWorkersApi::class, kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

import kotlin.concurrent.AtomicInt
import kotlin.native.concurrent.TransferMode
import kotlin.native.concurrent.Worker
import kotlin.native.ref.createCleaner
import kotlin.native.runtime.GC
import kotlin.time.TimeSource

// Kotlin/Native on Windows (mingwX64) can stop for good while its garbage collector starts the finalizer thread, once in a program's run:
//  - an ending thread runs its destructors under winpthreads' global lock, and the runtime's destructor waits for the lock of all workers;
//  - a thread that hands a worker a job holds that lock and, on the way back to Kotlin, pauses until the next collection is done
//    (GC.pauseOnTargetHeapOverflow);
//  - the collector can't begin that collection: it is in pthread_create for the finalizer thread, which needs winpthreads' lock.
// Each run ends by itself in about half a second, or never. Arguments: "" as it is, "pause" and "early" the two ways round it.
class Held(val n: Int) { val cleaner = createCleaner(n) { } }

val stop = AtomicInt(0)

// Apart, so that nothing on the stack still holds it as the collection runs.
@kotlin.native.NoInline fun drop(): Int = Held(0).n
fun early() { drop(); GC.collect() }

fun main(args: Array<String>) {
    val began = TimeSource.Monotonic.markNow()
    when (args.firstOrNull()) { "pause" -> GC.pauseOnTargetHeapOverflow = false; "early" -> early() }
    val ready = began.elapsedNow()
    val target = List(2) { Worker.start() }
    val busy = List(3) { n -> Worker.start().also { w -> w.execute(TransferMode.SAFE, { n }) { while (stop.value == 0) Worker.start().run { execute(TransferMode.SAFE, {}) { }; requestTermination(true) } } } } +
        List(3) { n -> Worker.start().also { w -> w.execute(TransferMode.SAFE, { target[n % 2] }) { t -> while (stop.value == 0) t.executeAfter(0) { } } } } +
        List(2) { Worker.start().also { w -> w.execute(TransferMode.SAFE, {}) { val kept = ArrayList<ByteArray>(); var i = 0; while (stop.value == 0) { kept.add(ByteArray(2000)); Held(i++); if (kept.size > 30_000) kept.clear() } } } }
    while (began.elapsedNow().inWholeMilliseconds < 400) ByteArray(100)
    stop.value = 1
    busy.forEach { it.requestTermination(true).result }
    println("ended, first step took $ready")
}
