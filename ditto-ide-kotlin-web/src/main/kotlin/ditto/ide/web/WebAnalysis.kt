package ditto.ide.web

import ditto.ide.AnalysisFiles
import ditto.ide.AnalysisFilesCodec
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KtlintLinks
import ditto.ide.gradle.GradleBuilds
import ditto.ide.gradle.GradleModel
import ditto.ide.library.AnalysisAnswers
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
 * The analysis in a page's worker, which answers what the desktop's does ([AnalysisAnswers]): one call at a time, each run to
 * its end. The page tells it its files first ([AnalysisFiles]): it has a file system of its own, in memory. Code is analysed
 * for a page, over Kotlin's standard library there; no Gradle runs, and there is no JDK.
 */
object WebAnalysis {
    /** [library]: the standard library's directory. Before any call. */
    fun start(library: Path) {
        // As the program's launcher names it.
        System.setProperty("toolkit.product", "dittocode")
        GradleBuilds.reads = false
        KtlintLinks.made = true
        KotlinColouring.classpath = { listOf(library) }
        KotlinColouring.platform = GradleModel.Platform(GradleModel.Platform.WASM, "js")
        AnalysisAnswers.serve(AnalysisFilesCodec) { WebFiles }
    }

    /** The reply to [message], as the page's client reads it. */
    fun answer(message: ByteArray): ByteArray = AnalysisAnswers.reply(message, ::run)

    /** Nothing waits where there is one thread: [call] has ended as this returns. */
    private fun run(call: suspend () -> Unit) {
        var ended: Result<Unit>? = null
        call.startCoroutine(Continuation(EmptyCoroutineContext) { ended = it })
        checkNotNull(ended) { "the analysis waits for what a page has not" }.getOrThrow()
    }
}

private object WebFiles : AnalysisFiles {
    override suspend fun changed(files: List<AnalysisFiles.Changed>) {
        for (file in files) {
            val path = Path.of(file.path)
            val bytes = file.bytes
            if (bytes == null) path.deleteIfExists()
            else Files.setLastModifiedTime(path.createParentDirectories().also { it.writeBytes(bytes) }, FileTime.fromMillis(file.time))
        }
    }
}
