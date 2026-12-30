@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ditto.ide

import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.ServiceFailure
import ditto.ide.code.kotlin.KotlinSymbolsCodec
import ditto.ide.code.warn
import ditto.ide.gradle.BuildModelsCodec
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.newFixedThreadPoolContext
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.AtomicLong
import kotlin.concurrent.Volatile
import toolkit.files.FilePath

/** The library [file] loaded, as [symbol]s are found in it; null where the system can't load it. */
internal expect fun loadLibrary(file: String): ((symbol: String) -> COpaquePointer?)?

/**
 * The analysis library a program may carry beside its Java ([FILE]): the JVM part's own code compiled natively
 * (ditto-ide-kotlin-native), answering the same services ([AnalysisMessages]) in this process with no Java. Loaded by the
 * first call. Once it can't be, or says that the project needs Java, every call goes to the program's Java, from then on.
 */
internal class AnalysisLibrary(private val file: FilePath, private val properties: Map<String, String>, private val gradle: () -> GradleRunner?) {
    /** The library's functions, by the thread each is called on: one of the program's own is joined to it first. */
    private class Loaded(private val isolate: COpaquePointer, symbol: (String) -> COpaquePointer?) {
        private val attach = checkNotNull(symbol("graal_attach_thread")).reinterpret<CFunction<(COpaquePointer?, CPointer<COpaquePointerVar>?) -> Int>>()
        private val start = checkNotNull(symbol("ditto_analysis_start")).reinterpret<CFunction<(COpaquePointer?, CPointer<ByteVar>?, Int) -> Int>>()
        private val call = checkNotNull(symbol("ditto_analysis_call")).reinterpret<CFunction<(COpaquePointer?, CPointer<ByteVar>?, Int, CPointer<CPointerVar<ByteVar>>?) -> Int>>()
        private val free = checkNotNull(symbol("ditto_analysis_free")).reinterpret<CFunction<(COpaquePointer?, CPointer<ByteVar>?) -> Unit>>()
        private val cancel = checkNotNull(symbol("ditto_analysis_cancel")).reinterpret<CFunction<(COpaquePointer?, Long) -> Unit>>()
        private val leave = checkNotNull(symbol("ditto_analysis_leave")).reinterpret<CFunction<(COpaquePointer?) -> Unit>>()

        private fun thread(): COpaquePointer = memScoped {
            val thread = alloc<COpaquePointerVar>()
            val result = attach(isolate, thread.ptr)
            check(result == 0) { "A thread could not join the analysis library ($result)" }
            checkNotNull(thread.value)
        }

        fun start(properties: ByteArray) = check(properties.usePinned { start(thread(), it.addressOf(0), properties.size) } == 0) { "The analysis library did not start" }

        fun call(message: ByteArray): ByteArray = memScoped {
            val thread = thread()
            val reply = alloc<CPointerVar<ByteVar>>()
            val size = message.usePinned { call(thread, it.addressOf(0), message.size, reply.ptr) }
            val bytes = checkNotNull(reply.value) { "The analysis library has no memory" }
            try {
                bytes.readBytes(size)
            } finally {
                free(thread, bytes)
            }
        }

        fun cancel(id: Long) = cancel(thread(), id)

        fun leave() = leave(thread())
    }

    private val loading = Mutex()

    @Volatile
    private var loaded: Loaded? = null

    // Done once Java answers in the library's place.
    private val left = CompletableDeferred<Unit>()

    /** Whether Java answers in its place. */
    val gone: Boolean get() = left.isCompleted

    private val ids = AtomicLong(0)

    // What was asked to be read and followed: Java is asked the same as it takes over.
    private val lock = SynchronizedObject()
    private val followed = LinkedHashSet<Pair<ServiceCodec<*>, List<Byte>>>()

    /** Preloads the native analysis library and its GraalVM isolate off the UI thread so first Kotlin analysis starts sooner. */
    fun warm() {
        if (!gone && loaded == null) GlobalScope.launch { started() }
    }

    /** Method [method] of [codec]'s service: its reply, or null where Java is to be asked. */
    suspend fun call(codec: ServiceCodec<*>, method: Int, request: ByteArray): ByteArray? {
        if (gone) return null
        val library = started() ?: return null
        if (method == 0 && (codec === BuildModelsCodec || codec === KotlinSymbolsCodec)) synchronized(lock) { followed += codec to request.asList() }
        return ask(library, codec, method, request)
    }

    private suspend fun ask(library: Loaded, codec: ServiceCodec<*>, method: Int, request: ByteArray): ByteArray? {
        val id = ids.incrementAndGet()
        val message = AnalysisMessages.call(AnalysisMessages.Call(id, codec.id, codec.version, method, request))
        val running = GlobalScope.async(calls) { library.call(message) }
        val reply = try {
            // Not waited for longer than the library answers: a call may be one that ends only with the next read of a build.
            select<ByteArray?> { running.onAwait { it }; left.onAwait { null } } ?: return null
        } catch (cancelled: CancellationException) {
            if (!running.isCompleted) GlobalScope.launch(cancels) { library.cancel(id) }
            throw cancelled
        }
        return when (val said = AnalysisMessages.reply(reply)) {
            is AnalysisMessages.Answer -> said.bytes
            is AnalysisMessages.Failure -> throw ServiceFailure(said.message, said.detail)
            is AnalysisMessages.NeedsJava -> null.also { leave("the project needs Java: ${said.why}") }
        }
    }

    /** What was asked to be followed, which Java is asked once. */
    fun followed(codec: ServiceCodec<*>): List<ByteArray> = synchronized(lock) {
        followed.filter { it.first === codec }.also { followed -> this.followed -= followed.toSet() }.map { it.second.toByteArray() }
    }

    private suspend fun started(): Loaded? {
        loaded?.let { return it }
        return loading.withLock {
            if (gone) return null
            loaded ?: runCatching { withContext(calls) { load() } }.onFailure { leave("it could not be loaded: ${it.message}") }.getOrNull()?.also {
                loaded = it
                GlobalScope.launch { runGradle(it) }
            }
        }
    }

    private fun load(): Loaded = memScoped {
        val symbol = checkNotNull(loadLibrary(file.text)) { "the system can't load ${file.text}" }
        val create = checkNotNull(symbol("graal_create_isolate")) { "it has no graal_create_isolate" }
            .reinterpret<CFunction<(COpaquePointer?, CPointer<COpaquePointerVar>?, CPointer<COpaquePointerVar>?) -> Int>>()
        val isolate = alloc<COpaquePointerVar>()
        val thread = alloc<COpaquePointerVar>()
        val result = create(null, isolate.ptr, thread.ptr)
        check(result == 0) { "it did not start ($result)" }
        Loaded(checkNotNull(isolate.value), symbol).also { it.start(AnalysisMessages.properties(properties)) }
    }

    /** Has the program's Java make each Gradle run the library asks for, side by side as they are asked. */
    private suspend fun runGradle(library: Loaded) {
        val asks = GradleAsksCodec.client { method, request -> ask(library, GradleAsksCodec, method, request) ?: throw CancellationException("the program's Java took over") }
        while (!gone) {
            val ask = asks.next()
            GlobalScope.launch {
                val answer = runCatching { checkNotNull(gradle()) { "This installation has no JVM runtime" }.run(ask.run) }
                asks.answered(ask.id, answer.getOrDefault(ByteArray(0)), answer.exceptionOrNull()?.let { it.message ?: it.toString() })
            }
        }
    }

    private fun leave(why: String) {
        if (!left.complete(Unit)) return
        warn("The native Kotlin analysis is not used: $why")
        loaded?.let { library -> GlobalScope.launch(calls) { library.leave() } }
    }

    companion object {
        /** The library's file, in the app directory beside the program's jars. */
        val FILE = if (Disk.windows) "ditto-analysis.dll" else if (Disk.mac) "libditto-analysis.dylib" else "libditto-analysis.so"

        // As many calls at once as the module bridge has with Java, and one for a cancel to be sent on while all wait.
        private val calls = newFixedThreadPoolContext(64, "analysis library")
        private val cancels = newSingleThreadContext("analysis library cancels")
    }
}
