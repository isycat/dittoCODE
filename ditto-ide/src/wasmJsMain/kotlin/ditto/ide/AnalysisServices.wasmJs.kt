@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide

import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.ServiceFailure
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import toolkit.files.FileKind
import toolkit.files.FilePath
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.js.JsString
import kotlin.js.Promise

/**
 * The analysis compiled to WebAssembly (ditto-ide-kotlin-web), where the page has it: one question at a time, in a worker,
 * which starts with the first. The page's files it reads are told to it as they change, before a question.
 */
internal actual object AnalysisServices {
    actual val available: Boolean by lazy(::installed)
    actual val readsBuilds: Boolean get() = false

    actual fun <S : Any> of(codec: ServiceCodec<S>, implementation: String): S = codec.client { method, request ->
        // Told whole though the question is taken back: what was looked up as changed counts as told.
        if (revision != PageFiles.revision) withContext(NonCancellable) { files.changed(changed()) }
        call(codec, method, request)
    }

    private val files = AnalysisFilesCodec.client { method, request -> call(AnalysisFilesCodec, method, request) }

    /** What the worker was told of: each file and the bytes it holds. */
    private val told = HashMap<FilePath, ByteArray>()
    private var revision = -1L

    private suspend fun call(codec: ServiceCodec<*>, method: Int, request: ByteArray): ByteArray {
        // A page cancels a question by taking it back before it is asked: it needs no number.
        val message = AnalysisMessages.call(AnalysisMessages.Call(0, codec.id, codec.version, method, request))
        val reply = suspendCancellableCoroutine<String?> { continuation ->
            val asked = ask(message.asString())
            continuation.invokeOnCancellation { cancel(asked) }
            asked.then(
                onFulfilled = { continuation.resume(it?.toString()); null },
                onRejected = { continuation.resumeWithException(IllegalStateException(it.toString())); null },
            )
        } ?: error("The Kotlin analysis failed")
        return when (val said = AnalysisMessages.reply(reply.asBytes())) {
            is AnalysisMessages.Answer -> said.bytes
            is AnalysisMessages.Failure -> throw ServiceFailure(said.message, said.detail)
            is AnalysisMessages.NeedsJava -> error("A page has no Java: ${said.why}")
        }
    }

    /** What changed of the files the analysis reads since this was last asked. */
    private fun changed(): List<AnalysisFiles.Changed> {
        revision = PageFiles.revision
        val now = HashMap<FilePath, ByteArray>()
        fun look(directory: FilePath) {
            for (entry in PageFiles.entriesNow(directory)) when {
                entry.kind != FileKind.DIRECTORY -> when {
                    isRead(entry.path.name) -> PageFiles.bytesNow(entry.path)?.let { now[entry.path] = it }
                    // Only that it is there: its class' name is known by it.
                    entry.path.name.endsWith(".java") -> now[entry.path] = NOTHING
                }
                // What a build makes, but a package may be called so.
                (entry.path.name != "build" || "/src/" in entry.path.text) && !entry.path.name.startsWith('.') -> look(entry.path)
            }
        }
        look(FilePath.of("/"))
        val changed = now.filter { (path, bytes) -> told[path] !== bytes }.map { (path, bytes) -> AnalysisFiles.Changed(path.text, PageFiles.modifiedNow(path) ?: 0, bytes) }
        val gone = (told.keys - now.keys).map { AnalysisFiles.Changed(it.text, 0, null) }
        told.clear()
        told += now
        return changed + gone
    }

    /** Whether the analysis reads files named [name]: Kotlin, what a Gradle build is read from (GradleText), and how to format. */
    private fun isRead(name: String) = name.endsWith(".kt") || name.endsWith(".kts") || name.endsWith(".gradle") || name.endsWith(".versions.toml") || name == ".editorconfig"
    private val NOTHING = ByteArray(0)

    private fun ByteArray.asString(): String = CharArray(size) { (this[it].toInt() and 0xff).toChar() }.concatToString()
    private fun String.asBytes(): ByteArray = ByteArray(length) { this[it].code.toByte() }
}

private fun installed(): Boolean = js("typeof globalThis.dittoKotlin === 'function'")
private fun ask(message: String): Promise<JsString?> = js("globalThis.dittoKotlin(message)")
private fun cancel(reply: Promise<JsString?>): Unit = js("reply.cancel()")
