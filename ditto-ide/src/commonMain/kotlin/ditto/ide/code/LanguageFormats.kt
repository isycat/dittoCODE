package ditto.ide.code

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.call

/**
 * The formatters that run on the JVM (ktlint, rustfmt, clang-format, Taplo), as a service: the native program has them
 * from the JVM it starts inside itself (the module bridge), the same formatters as the JVM program's.
 */
interface LanguageFormats {
    /** [text] of [file] in the language [language] (its [Language.id]) formatted where the editor indents with [indent]. */
    suspend fun format(language: String, text: String, file: String?, indent: String): Formatted

    /** Gets [language]'s formatter ready, so its first format does not wait. */
    suspend fun warm(language: String)
}

/** A format's [text], or why it left the text as it was ([reason], as the formatter says it). */
class Formatted(val text: String?, val reason: String?)

/** The names of the formatters [LanguageFormats] runs, to say: the same in both programs. */
object FormatterNames {
    const val KTLINT = "ktlint"
    const val RUSTFMT = "rustfmt"
    const val CLANG_FORMAT = "clang-format"
    const val TAPLO = "Taplo"
}

/** [LanguageFormats]' calls as messages. */
object LanguageFormatsCodec : ServiceCodec<LanguageFormats> {
    override val id = "ditto.ide.code.LanguageFormats"
    override val version = 1

    /** The JVM's implementation. */
    const val IMPLEMENTATION = "ditto.ide.code.JvmLanguageFormats"

    private const val FORMAT = 0
    private const val WARM = 1

    override fun client(calls: ServiceCalls): LanguageFormats = object : LanguageFormats {
        override suspend fun format(language: String, text: String, file: String?, indent: String) =
            calls.call(FORMAT, { string(language); string(text); optional(file); string(indent) }) { Formatted(optional(), optional()) }

        override suspend fun warm(language: String) = calls.call(WARM, { string(language) }) { }
    }

    override suspend fun dispatch(service: LanguageFormats, method: Int, request: MessageReader, reply: MessageWriter) = when (method) {
        FORMAT -> {
            val formatted = service.format(request.string(), request.string(), request.optional(), request.string())
            reply.optional(formatted.text)
            reply.optional(formatted.reason)
        }
        WARM -> service.warm(request.string())
        else -> error("$id has no call $method")
    }

    private fun MessageWriter.optional(text: String?) {
        boolean(text != null)
        if (text != null) string(text)
    }

    private fun MessageReader.optional(): String? = if (boolean()) string() else null
}
