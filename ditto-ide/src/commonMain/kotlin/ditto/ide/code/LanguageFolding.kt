package ditto.ide.code

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.call

/**
 * The fold regions of the languages whose parsers run on the JVM (Kotlin's PSI, Rust's syntax library), as a service:
 * the native program has them from the JVM it starts inside itself, as the JVM program finds them.
 */
interface LanguageFolding {
    /** The fold regions of [text] in the language [language] (its [Language.id]); none for a language without folding there. */
    suspend fun regions(language: String, text: String): List<FoldRegion>
}

/** [LanguageFolding]'s calls as messages. */
object LanguageFoldingCodec : ServiceCodec<LanguageFolding> {
    override val id = "ditto.ide.code.LanguageFolding"
    override val version = 1

    /** The JVM's implementation. */
    const val IMPLEMENTATION = "ditto.ide.code.JvmLanguageFolding"

    private const val REGIONS = 0

    override fun client(calls: ServiceCalls): LanguageFolding = object : LanguageFolding {
        override suspend fun regions(language: String, text: String) = calls.call(REGIONS, { string(language); string(text) }) {
            list { FoldRegion(int(), int(), string(), boolean()) }
        }
    }

    override suspend fun dispatch(service: LanguageFolding, method: Int, request: MessageReader, reply: MessageWriter) = when (method) {
        REGIONS -> reply.list(service.regions(request.string(), request.string())) { int(it.start); int(it.end); string(it.placeholder); boolean(it.collapsedByDefault) }
        else -> error("$id has no call $method")
    }
}
