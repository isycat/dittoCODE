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
import ditto.ide.code.kotlin.KotlinSymbolsCodec
import ditto.ide.gradle.AskedGradle
import ditto.ide.gradle.BuildModelsCodec
import ditto.ide.gradle.JvmBuildModels
import java.util.concurrent.ConcurrentHashMap

/**
 * The analysis' services by their codecs, each made when it is first asked for: what the JVM program calls, the library it
 * is compiled to answers with ([AnalysisServer]), and a page's worker too (ditto-ide-kotlin-web).
 */
object AnalysisAnswers {
    private class Served<S : Any>(val codec: ServiceCodec<S>, service: () -> S) {
        val service by lazy(service)

        suspend fun dispatch(method: Int, request: ByteArray): ByteArray =
            MessageWriter().also { codec.dispatch(service, method, MessageReader(request), it) }.toBytes()
    }

    private val served = ConcurrentHashMap<String, Served<*>>()

    init {
        serve(KotlinAnalysesCodec, ::JvmKotlinAnalyses)
        serve(KotlinSymbolsCodec, ::JvmKotlinSymbols)
        serve(LanguageFoldingCodec, ::JvmLanguageFolding)
        serve(LanguageFormatsCodec, ::JvmLanguageFormats)
        serve(BuildModelsCodec, ::JvmBuildModels)
        serve(GradleAsksCodec, AskedGradle::asks)
    }

    /** What it answers, by the services' names. */
    internal val names: Set<String> get() = served.keys.toSet()

    /** Has [service] answer for [codec] too: one that only a program of its own kind has. */
    fun <S : Any> serve(codec: ServiceCodec<S>, service: () -> S) {
        served[codec.id] = Served(codec, service)
    }

    @Suppress("UNCHECKED_CAST")
    internal fun <S : Any> service(codec: ServiceCodec<S>): S = checkNotNull(served[codec.id]) { "The analysis has no ${codec.id}" }.service as S

    internal suspend fun answer(call: AnalysisMessages.Call): ByteArray {
        val part = checkNotNull(served[call.service]) { "The analysis has no ${call.service}" }
        check(part.codec.version == call.version) { "${call.service} ${call.version} was asked for, and the analysis' is ${part.codec.version}" }
        return part.dispatch(call.method, call.request)
    }

    internal fun failure(failure: Throwable) = AnalysisMessages.Failure(failure.message ?: failure.toString(), failure.stackTraceToString())

    /** The reply to [message] (an [AnalysisMessages.Call]), made as [run] runs it to its end: a failure's too. */
    fun reply(message: ByteArray, run: (suspend () -> Unit) -> Unit): ByteArray = AnalysisMessages.reply(
        try {
            val call = AnalysisMessages.call(message)
            lateinit var answer: ByteArray
            run { answer = answer(call) }
            AnalysisMessages.Answer(answer)
        } catch (failure: Throwable) {
            failure.printStackTrace()
            failure(failure)
        },
    )
}
