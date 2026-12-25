package ditto.ide.library

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCodec
import ditto.ide.AnalysisMessages
import ditto.ide.GradleAsksCodec
import ditto.ide.code.JvmLanguageFolding
import ditto.ide.code.JvmLanguageFormats
import ditto.ide.code.LanguageFoldingCodec
import ditto.ide.code.LanguageFormatsCodec
import ditto.ide.code.kotlin.JvmKotlinAnalyses
import ditto.ide.code.kotlin.JvmKotlinSymbols
import ditto.ide.code.kotlin.KotlinAnalysesCodec
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KotlinFolding
import ditto.ide.code.kotlin.KotlinFormat
import ditto.ide.code.kotlin.KotlinSymbolsCodec
import ditto.ide.gradle.AskedGradle
import ditto.ide.gradle.BuildModelsCodec
import ditto.ide.gradle.GradleBuilds
import ditto.ide.gradle.JvmBuildModels
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking

/**
 * The JVM part's services as a library answers them: this code compiled natively (GraalVM, ditto-ide-kotlin-native), in
 * the native program's process. Its entry points call [start] once, then [call] from several threads at once, each call on
 * the thread that made it, and [cancel] for one the program no longer waits for. A call that needs what only Java can do
 * says so ([AnalysisMessages.NeedsJava]), and the program asks its Java from then on ([leave]).
 */
internal object AnalysisServer {
    private class Served<S : Any>(val codec: ServiceCodec<S>, service: () -> S) {
        private val service by lazy(service)

        suspend fun dispatch(method: Int, request: ByteArray): ByteArray =
            MessageWriter().also { codec.dispatch(service, method, MessageReader(request), it) }.toBytes()
    }

    // Folding and formatting are Kotlin's alone here: the language modules, with their interfaces, are the program's.
    private val served = listOf(
        Served(KotlinAnalysesCodec, ::JvmKotlinAnalyses), Served(KotlinSymbolsCodec, ::JvmKotlinSymbols),
        Served(LanguageFoldingCodec) { JvmLanguageFolding { language -> KotlinFolding.takeIf { language == KOTLIN } } },
        Served(LanguageFormatsCodec) { JvmLanguageFormats { language -> KotlinFormat.takeIf { language == KOTLIN } } },
        Served(BuildModelsCodec, ::JvmBuildModels), Served(GradleAsksCodec, AskedGradle::asks),
    ).associateBy { it.codec.id }

    private val lock = Any()

    // The calls running, by their ids; and those cancelled before they started here, the last few. Guarded by [lock].
    private val running = HashMap<Long, Job>()
    private val cancelledEarly = LinkedHashSet<Long>()

    /** Before any call: the Java properties ([AnalysisMessages.properties]) the program's Java is started with. */
    @JvmStatic
    fun start(properties: ByteArray) {
        for ((name, value) in AnalysisMessages.properties(properties)) System.setProperty(name, value)
        GradleBuilds.runs = AskedGradle
        LibraryRest.start()
    }

    @JvmStatic
    fun call(message: ByteArray): ByteArray {
        // A thread of the program's has no class loader, which those it makes take theirs from.
        val thread = Thread.currentThread()
        if (thread.contextClassLoader == null) thread.contextClassLoader = ClassLoader.getSystemClassLoader()
        val reply = try {
            answer(AnalysisMessages.call(message))
        } catch (failure: LinkageError) {
            // A class or member that was not compiled in.
            AnalysisMessages.NeedsJava(failure.toString())
        } catch (failure: UnsupportedOperationException) {
            AnalysisMessages.NeedsJava(failure.toString())
        } catch (failure: Throwable) {
            AnalysisMessages.Failure(failure.message ?: failure.toString(), failure.stackTraceToString())
        }
        return AnalysisMessages.reply(reply)
    }

    private fun answer(call: AnalysisMessages.Call): AnalysisMessages.Reply = runBlocking {
        val part = checkNotNull(served[call.service]) { "The analysis library has no ${call.service}" }
        check(part.codec.version == call.version) { "${call.service} ${call.version} was asked for, and the library's is ${part.codec.version}" }
        val job = coroutineContext.job
        synchronized(lock) { if (cancelledEarly.remove(call.id)) job.cancel() else running[call.id] = job }
        LibraryRest.used()
        try {
            val answer = part.dispatch(call.method, call.request)
            NeedsJava.why?.let(AnalysisMessages::NeedsJava) ?: AnalysisMessages.Answer(answer)
        } finally {
            synchronized(lock) { running.remove(call.id) }
            LibraryRest.used()
        }
    }

    @JvmStatic
    fun cancel(id: Long) = synchronized(lock) {
        val job = running[id]
        if (job != null) job.cancel()
        else {
            cancelledEarly += id
            if (cancelledEarly.size > CANCELLED_KEPT) cancelledEarly.remove(cancelledEarly.first())
        }
    }

    /** The program goes on with its Java: every call ends, and what the analysis holds is given back. */
    @JvmStatic
    fun leave() {
        synchronized(lock) { running.values.toList() }.forEach { it.cancel() }
        GradleBuilds.forget()
        KotlinColouring.release()
        LibraryRest.used()
    }

    /** Kotlin's id among the languages. */
    private const val KOTLIN = "kotlin"

    private const val CANCELLED_KEPT = 64
}

/**
 * Gives the library's heap back to the system once the work that filled it is over, as [ditto.ide.HeapRest] does Java's:
 * collected whole once, when nothing was asked for [QUIET_MILLIS] and no file waits to be analysed.
 */
private object LibraryRest {
    private const val QUIET_MILLIS = 10_000L

    @Volatile
    private var last = System.nanoTime()

    @Volatile
    private var rested = true

    fun used() {
        last = System.nanoTime()
        rested = false
    }

    fun start() {
        kotlin.concurrent.thread(name = "ditto library rest", isDaemon = true) {
            while (true) {
                Thread.sleep(1_000)
                if (rested || System.nanoTime() - last < QUIET_MILLIS * 1_000_000 || GradleBuilds.analysing()) continue
                rested = true
                System.gc()
            }
        }
    }
}
