package ditto.ide.web

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import ditto.ide.code.kotlin.JvmKotlinAnalyses
import ditto.ide.code.kotlin.KotlinAnalysesCodec
import ditto.ide.code.kotlin.KotlinColouring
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
 * a call at a time, each run to its end. The page's Kotlin files are given to it first ([FILES]): it has a file system of
 * its own, in memory. Code is analysed for a page, over Kotlin's standard library there; no Gradle runs, and there is no JDK.
 */
object WebAnalysis {
    /** The files that changed: how many, and of each its path, whether it is there, and then when it changed and its bytes. */
    private const val FILES = -1

    private val analyses by lazy(::JvmKotlinAnalyses)

    /** [library]: the standard library's directory. Before any call. */
    fun start(library: Path) {
        // As the program's launcher names it.
        System.setProperty("toolkit.product", "dittocode")
        GradleBuilds.reads = false
        KotlinColouring.classpath = { listOf(library) }
        KotlinColouring.platform = GradleModel.Platform(GradleModel.Platform.WASM, "js")
    }

    /** The reply to call [method], after a 1; a failure's words after a 0. */
    fun answer(method: Int, request: ByteArray): ByteArray {
        val reply = MessageWriter()
        return try {
            reply.boolean(true)
            if (method == FILES) files(MessageReader(request)) else run { KotlinAnalysesCodec.dispatch(analyses, method, MessageReader(request), reply) }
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
    }
}
