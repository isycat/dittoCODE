package ditto.ide.web

import ditto.ide.AnalysisFiles
import ditto.ide.AnalysisFilesCodec
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KotlinUnread
import ditto.ide.code.kotlin.KtlintLinks
import ditto.ide.gradle.GradleBuilds
import ditto.ide.gradle.GradleModel
import ditto.ide.gradle.GradleText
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
 * for a page, over Kotlin's standard library there; there is no JDK, and no Gradle runs: a build is known by its files' text
 * ([GradleText]), as on the desktop until Gradle has read it.
 */
object WebAnalysis {
    /** [library]: the standard library's directory; [javaNames]: [KotlinUnread.javaNames]; [fetch]: [PageLibraries]'. Before any call. */
    fun start(library: Path, javaNames: Set<String>, fetch: (String) -> ByteArray?) {
        // As the program's launcher names it.
        System.setProperty("toolkit.product", "dittocode")
        GradleBuilds.reads = false
        KotlinUnread.javaNames = javaNames
        KtlintLinks.made = true
        KotlinColouring.classpath = { listOf(library) }
        KotlinColouring.platform = GradleModel.Platform(GradleModel.Platform.WASM, "js")
        GradleText.libraries = PageLibraries(fetch)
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
        var builds = false
        for (file in files) if (take(file)) builds = true
        // Read again as one of their files is next asked about.
        if (builds) GradleBuilds.forget()
    }

    /** Takes in one file. Whether a build may be read otherwise for it: by its scripts, its Java, or Kotlin in a source set not there before. */
    private fun take(file: AnalysisFiles.Changed): Boolean {
        val path = Path.of(file.path)
        val before = Files.exists(path)
        val bytes = file.bytes
        if (bytes == null) path.deleteIfExists()
        else Files.setLastModifiedTime(path.createParentDirectories().also { it.writeBytes(bytes) }, FileTime.fromMillis(file.time))
        val name = path.fileName.toString()
        return GradleText.reads(name) || before != (bytes != null) && (name.endsWith(".java") || name.endsWith(".kt") && !GradleBuilds.isCodeRootAbove(path))
    }
}
