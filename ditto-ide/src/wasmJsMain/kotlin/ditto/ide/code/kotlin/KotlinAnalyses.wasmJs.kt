@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.code.kotlin

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import ditto.ide.PageFiles
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.js.JsString
import kotlin.js.Promise
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import toolkit.files.FileKind
import toolkit.files.FilePath

internal val kotlinInPage: Boolean by lazy(::installed)

private fun installed(): Boolean = js("typeof globalThis.dittoKotlin === 'function'")
private fun ask(method: Int, request: () -> String): Promise<JsString?> = js("globalThis.dittoKotlin(method, request)")
private fun cancel(reply: Promise<JsString?>): Unit = js("reply.cancel()")

/**
 * The desktop's own analysis, compiled to WebAssembly (ditto-ide-kotlin-web), where the page has it: one question at a time,
 * in a worker, which starts with the first. The page's Kotlin files are told to it as they change, before a question.
 */
internal actual val kotlinAnalyses: KotlinAnalyses? = if (!kotlinInPage) null else object : KotlinAnalyses by KotlinAnalysesCodec.client(PageWorker.service(0)) {
    // No Gradle runs in a page: a build is read as text, with the question that needs it.
    override suspend fun buildRead(revision: Long): Long = awaitCancellation()

    // Asked of every file that opens, which is not to load Kotlin's compiler: a page has no dialects but its own.
    override suspend fun declarationExtensions(): List<String> = emptyList()
}

/** The worker the page's Kotlin runs in, where it has one ([kotlinInPage]), as [PageKotlin] numbers its calls. */
internal object PageWorker {
    /** What the worker was told of: each file and the bytes it holds. */
    private val told = HashMap<FilePath, ByteArray>()
    private var revision = -1L

    /** The service whose calls are numbered from [first]. */
    fun service(first: Int): ServiceCalls = object : ServiceCalls {
        override suspend fun call(method: Int, request: ByteArray): ByteArray {
            if (revision != PageFiles.revision) answered(PageKotlin.FILES) { files() }
            return answered(first + method) { request }
        }
    }

    private suspend fun answered(method: Int, request: () -> ByteArray): ByteArray {
        val reply = suspendCancellableCoroutine<String?> { continuation ->
            val asked = ask(method) { request().asString() }
            continuation.invokeOnCancellation { cancel(asked) }
            asked.then(
                onFulfilled = { continuation.resume(it?.toString()); null },
                onRejected = { continuation.resumeWithException(IllegalStateException(it.toString())); null },
            )
        } ?: error("The Kotlin analysis failed")
        val bytes = reply.asBytes()
        if (bytes[0].toInt() == 0) error(MessageReader(bytes.copyOfRange(1, bytes.size)).string())
        return bytes.copyOfRange(1, bytes.size)
    }

    /** What changed of the page's Kotlin files since this was last asked. */
    private fun files(): ByteArray {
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
        val changed = now.filter { (path, bytes) -> told[path] !== bytes }
        val gone = told.keys - now.keys
        val message = MessageWriter()
        message.int(changed.size + gone.size)
        for ((path, bytes) in changed) {
            message.string(path.text)
            message.boolean(true)
            message.long(PageFiles.modifiedNow(path) ?: 0)
            message.bytes(bytes)
        }
        for (path in gone) {
            message.string(path.text)
            message.boolean(false)
        }
        told.clear()
        told += now
        return message.toBytes()
    }

    /** Whether the analysis reads files named [name]: Kotlin, what a Gradle build is read from (GradleText), and how to format. */
    private fun isRead(name: String) = name.endsWith(".kt") || name.endsWith(".kts") || name.endsWith(".gradle") || name.endsWith(".versions.toml") || name == ".editorconfig"
    private val NOTHING = ByteArray(0)

    private fun ByteArray.asString(): String = CharArray(size) { (this[it].toInt() and 0xff).toChar() }.concatToString()
    private fun String.asBytes(): ByteArray = ByteArray(length) { this[it].code.toByte() }
}
