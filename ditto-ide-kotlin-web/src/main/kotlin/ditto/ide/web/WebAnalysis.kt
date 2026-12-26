package ditto.ide.web

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import ditto.ide.code.LanguageFoldingCodec
import ditto.ide.code.LanguageFormatsCodec
import ditto.ide.code.kotlin.JvmKotlinAnalyses
import ditto.ide.code.kotlin.KotlinAnalysesCodec
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KotlinFormat
import ditto.ide.code.kotlin.KotlinSymbolsCodec
import ditto.ide.code.kotlin.KtlintLinks
import ditto.ide.code.kotlin.PageKotlin
import ditto.ide.gradle.GradleBuilds
import ditto.ide.gradle.GradleModel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.writeBytes

/**
 * The Kotlin analysis in a page's worker, which asks it as [KotlinAnalysesCodec] says (ditto-ide's KotlinAnalyses.wasmJs.kt):
 * and for Kotlin's folding, formatter and symbols, as [PageKotlin] numbers the calls: one at a time, each run to its end.
 * The page's Kotlin files are given to it first ([PageKotlin.FILES]): it has a file system of
 * its own, in memory. Code is analysed for a page, over Kotlin's standard library there; no Gradle runs, and there is no JDK.
 */
object WebAnalysis {
    private val analyses by lazy(::JvmKotlinAnalyses)

    /** [library]: the standard library's directory. Before any call. */
    fun start(library: Path) {
        // As the program's launcher names it.
        System.setProperty("toolkit.product", "dittocode")
        GradleBuilds.reads = false
        KtlintLinks.made = true
        KotlinColouring.classpath = { listOf(library) }
        KotlinColouring.platform = GradleModel.Platform(GradleModel.Platform.WASM, "js")
    }

    /** The reply to call [method], after a 1; a failure's words after a 0. */
    fun answer(method: Int, request: ByteArray): ByteArray {
        val reply = MessageWriter()
        return try {
            reply.boolean(true)
            val asked = MessageReader(request)
            when {
                method == PageKotlin.FILES -> files(asked)
                method >= PageKotlin.SYMBOLS -> run { KotlinSymbolsCodec.dispatch(WebSymbols, method - PageKotlin.SYMBOLS, asked, reply) }
                method >= PageKotlin.FORMATS -> run { LanguageFormatsCodec.dispatch(WebFormats, method - PageKotlin.FORMATS, asked, reply) }
                method >= PageKotlin.FOLDING -> run { LanguageFoldingCodec.dispatch(WebFolding, method - PageKotlin.FOLDING, asked, reply) }
                else -> run { KotlinAnalysesCodec.dispatch(analyses, method, asked, reply) }
            }
            reply.toBytes()
        } catch (failure: Throwable) {
            failure.printStackTrace()
            MessageWriter().apply { boolean(false); string(failure.toString()) }.toBytes()
        }
    }

    /** Nothing waits where there is one thread: [call] has ended as this returns. */
    private fun run(call: suspend () -> Unit) {
        var ended: Result<Unit>? = null
        call.startCoroutine(Continuation(EmptyCoroutineContext) { ended = it })
        checkNotNull(ended) { "the analysis waits for what a page has not" }.getOrThrow()
    }

    private fun files(changed: MessageReader) = repeat(changed.int()) {
        val file = Path.of(changed.string())
        if (changed.boolean()) {
            val modified = changed.long()
            file.createParentDirectories().writeBytes(changed.bytes())
            Files.setLastModifiedTime(file, FileTime.fromMillis(modified))
        } else file.deleteIfExists()
        if (file.fileName.toString() == ".editorconfig") KotlinFormat.reloadEditorConfig(file)
    }
}
