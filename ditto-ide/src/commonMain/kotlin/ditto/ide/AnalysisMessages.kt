package ditto.ide

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.call
import ditto.ide.code.LanguageFoldingCodec
import ditto.ide.code.LanguageFormatsCodec
import ditto.ide.code.kotlin.KotlinAnalysesCodec
import ditto.ide.code.kotlin.KotlinSymbolsCodec
import ditto.ide.gradle.BuildModelsCodec

/**
 * What crosses between a native program and its analysis library: the JVM part's own code compiled natively (GraalVM,
 * ditto-ide-kotlin-native), which answers the same services by the same messages without Java.
 */
internal object AnalysisMessages {
    /**
     * The services it answers, all a program asks its editor's JVM part for ([AnalysisServices]). Any other is Java's alone,
     * as the documents of a plugin's editor are, whose jars are loaded as the program runs.
     */
    val services: List<ServiceCodec<*>> = listOf(KotlinAnalysesCodec, KotlinSymbolsCodec, LanguageFoldingCodec, LanguageFormatsCodec, BuildModelsCodec)

    /** One call [id] of method [method] of [service] at [version], with its codec's [request]. */
    class Call(val id: Long, val service: String, val version: Int, val method: Int, val request: ByteArray)

    fun call(call: Call): ByteArray = MessageWriter().apply {
        long(call.id)
        string(call.service)
        int(call.version)
        int(call.method)
        bytes(call.request)
    }.toBytes()

    fun call(bytes: ByteArray): Call = MessageReader(bytes).run { Call(long(), string(), int(), int(), bytes()) }

    sealed interface Reply

    /** What the call answered, by its codec. */
    class Answer(val bytes: ByteArray) : Reply

    /** The call failed as it would in Java: why, and where. */
    class Failure(val message: String, val detail: String) : Reply

    /** The code asked about needs Java, [why]: a compiler plugin the library was not built with, say. */
    class NeedsJava(val why: String) : Reply

    fun reply(reply: Reply): ByteArray = MessageWriter().apply {
        when (reply) {
            is Answer -> { int(0); bytes(reply.bytes) }
            is Failure -> { int(1); string(reply.message); string(reply.detail) }
            is NeedsJava -> { int(2); string(reply.why) }
        }
    }.toBytes()

    fun reply(bytes: ByteArray): Reply = MessageReader(bytes).run {
        when (val kind = int()) {
            0 -> Answer(bytes())
            1 -> Failure(string(), string())
            2 -> NeedsJava(string())
            else -> error("The analysis library answered with $kind")
        }
    }

    /** The Java properties the library starts with, by their names. */
    fun properties(properties: Map<String, String>): ByteArray =
        MessageWriter().apply { list(properties.entries.toList()) { (name, value) -> string(name); string(value) } }.toBytes()

    fun properties(bytes: ByteArray): Map<String, String> = MessageReader(bytes).list { string() to string() }.toMap()
}

/**
 * The Gradle runs the analysis library asks for: Gradle's Tooling API loads each build's own Gradle, which only Java can.
 * The program takes each to the Java it carries ([GradleRunner]) and brings its answer back, reading neither.
 */
internal interface GradleAsks {
    /** Waits for the next run asked for. */
    suspend fun next(): Ask

    /** What run [id] gave: its [answer], or why there is none ([failure]). */
    suspend fun answered(id: Long, answer: ByteArray, failure: String?)

    class Ask(val id: Long, val run: ByteArray)
}

internal object GradleAsksCodec : ServiceCodec<GradleAsks> {
    override val id = "ditto.ide.GradleAsks"
    override val version = 1

    private const val NEXT = 0
    private const val ANSWERED = 1

    override fun client(calls: ServiceCalls): GradleAsks = object : GradleAsks {
        override suspend fun next() = calls.call(NEXT, { }) { GradleAsks.Ask(long(), bytes()) }

        override suspend fun answered(id: Long, answer: ByteArray, failure: String?) =
            calls.call(ANSWERED, { long(id); bytes(answer); boolean(failure != null); failure?.let(::string) }) { }
    }

    override suspend fun dispatch(service: GradleAsks, method: Int, request: MessageReader, reply: MessageWriter) = when (method) {
        NEXT -> service.next().let { reply.long(it.id); reply.bytes(it.run) }
        ANSWERED -> service.answered(request.long(), request.bytes(), if (request.boolean()) request.string() else null)
        else -> error("$id has no call $method")
    }
}

/** Runs Gradle for the analysis library, in the Java the program carries: what is asked and answered are the library's own bytes. */
internal interface GradleRunner {
    suspend fun run(ask: ByteArray): ByteArray
}

internal object GradleRunnerCodec : ServiceCodec<GradleRunner> {
    override val id = "ditto.ide.GradleRunner"
    override val version = 1

    /** The JVM's implementation. */
    const val IMPLEMENTATION = "ditto.ide.gradle.JvmGradleRunner"

    override fun client(calls: ServiceCalls): GradleRunner = object : GradleRunner {
        override suspend fun run(ask: ByteArray) = calls.call(0, { bytes(ask) }) { bytes() }
    }

    override suspend fun dispatch(service: GradleRunner, method: Int, request: MessageReader, reply: MessageWriter) = reply.bytes(service.run(request.bytes()))
}
