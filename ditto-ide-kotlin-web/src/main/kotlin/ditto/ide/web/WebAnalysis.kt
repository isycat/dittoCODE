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
import ditto.ide.code.kotlin.KotlinUnread
import ditto.ide.code.kotlin.KtlintLinks
import ditto.ide.code.kotlin.PageKotlin
import ditto.ide.gradle.GradleBuilds
import ditto.ide.gradle.GradleModel
import ditto.ide.gradle.GradleText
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
 * its own, in memory. Code is analysed for a page, over Kotlin's standard library there; there is no JDK, and no Gradle runs:
 * a build is known by its files' text ([GradleText]), as on the desktop until Gradle has read it.
 */
object WebAnalysis {
    private val analyses by lazy(::JvmKotlinAnalyses)

    /** [library]: the standard library's directory; [javaNames]: [KotlinUnread.javaNames]. Before any call. */
    fun start(library: Path, javaNames: Set<String>) {
        // As the program's launcher names it.
        System.setProperty("toolkit.product", "dittocode")
        KotlinUnread.javaNames = javaNames
        KtlintLinks.made = true
        KotlinColouring.classpath = { listOf(library) }
        KotlinColouring.platform = GradleModel.Platform(GradleModel.Platform.WASM, "js")
        GradleBuilds.reads = false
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

    private fun files(changed: MessageReader) {
        var builds = false
        repeat(changed.int()) { if (file(changed)) builds = true }
        // Read again as one of their files is next asked about.
        if (builds) GradleBuilds.forget()
    }

    /** Takes in one file that changed. Whether a build may be read otherwise for it: by its scripts, its Java, or Kotlin in a source set not there before. */
    private fun file(changed: MessageReader): Boolean {
        val file = Path.of(changed.string())
        val before = Files.exists(file)
        val there = changed.boolean()
        if (there) {
            val modified = changed.long()
            file.createParentDirectories().writeBytes(changed.bytes())
            Files.setLastModifiedTime(file, FileTime.fromMillis(modified))
        } else file.deleteIfExists()
        val name = file.fileName.toString()
        if (name == ".editorconfig") KotlinFormat.reloadEditorConfig(file)
        return GradleText.reads(name) || before != there && (name.endsWith(".java") || name.endsWith(".kt") && !GradleBuilds.isCodeRootAbove(file))
    }
}
