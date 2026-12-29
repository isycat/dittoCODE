package ditto.ide.code

import kotlin.concurrent.Volatile
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import toolkit.shell.ChildProcess

/**
 * A language server (rust-analyzer, slangd) spoken to as VS Code speaks to one: JSON-RPC 2.0 over its standard input
 * and output, each message after a `Content-Length` header (the Language Server Protocol's base protocol). Requests
 * answer through [request]; what the server says unasked (diagnostics, progress) goes to [onNotification]; what it
 * asks of the client is answered by [onRequest], or as "not supported".
 */
class LanguageServer(
    private val process: ChildProcess,
    private val name: String,
    private val onNotification: (method: String, params: JsonElement?) -> Unit,
    private val onRequest: (method: String, params: JsonElement?) -> JsonElement? = { _, _ -> null },
) : AutoCloseable {
    private val ids = atomic(0)
    private val lock = SynchronizedObject()
    private val waiting = HashMap<Int, CompletableDeferred<Answer?>>()

    /** Why the server stopped, once it has; null while it runs. */
    @Volatile
    var stopped: String? = null
        private set

    /** Completed with why it stopped, once it has. */
    val ended = CompletableDeferred<String>()

    /** Completed once the process has ended and its handles are closed. */
    val exited = CompletableDeferred<Unit>()

    private var closing = false

    // What it writes to its standard error, kept short, for saying why it stopped.
    private val errors = StringBuilder()

    // Messages to the server, written in order by one reader of the queue, so no caller (the UI thread among them) waits on its pipe.
    private val outbox = Channel<ByteArray>(Channel.UNLIMITED)

    // Its three pipes, each read or written on a thread of the IO dispatcher's, as their reads and writes block.
    private val pipes = CoroutineScope(SupervisorJob() + ditto.ide.ioDispatcher)

    init {
        pipes.launch { read() }
        pipes.launch { write() }
        pipes.launch { readErrors() }
    }

    /** The last lines it wrote to its standard error. */
    fun errorTail(): String = synchronized(lock) { errors.toString().trim().lines().takeLast(5).joinToString("\n") }

    /** A server's answer: its [result], or the [error] it answered with instead (its message). */
    class Answer(val result: JsonElement?, val error: String?)

    /** Asks [method] of the server and waits for its answer, at most [timeoutMillis]; null where it gave none in time or failed. */
    suspend fun request(method: String, params: JsonElement?, timeoutMillis: Long = 30_000): JsonElement? =
        // An error answers as null: the feature that asked shows nothing, as VS Code's do.
        ask(method, params, timeoutMillis)?.takeIf { it.error == null }?.result

    /** Asks [method] of the server and waits for its answer, an error's message included, at most [timeoutMillis]; null where it gave none in time. */
    suspend fun ask(method: String, params: JsonElement?, timeoutMillis: Long = 30_000): Answer? {
        if (stopped != null) return null
        val id = ids.incrementAndGet()
        val answer = CompletableDeferred<Answer?>()
        synchronized(lock) { waiting[id] = answer }
        // Stopped as it was asked: answered now, not at the time limit.
        if (stopped != null) { forget(id); return null }
        send(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        })
        val got = try {
            withTimeoutOrNull(timeoutMillis) { answer.await() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            // No longer wanted (newer text asks again): the server stops working on it, as VS Code cancels a request.
            if (forget(id)) notify("$/cancelRequest", buildJsonObject { put("id", id) })
            throw cancelled
        }
        if (forget(id) && got == null) {
            // Not answered in time: the server is told to stop working on it, as VS Code cancels a request.
            notify("$/cancelRequest", buildJsonObject { put("id", id) })
        }
        return got
    }

    /** Takes [id] off the requests waiting for an answer; whether it was still waiting. */
    private fun forget(id: Int): Boolean = synchronized(lock) { waiting.remove(id) != null }

    /** Tells the server [method], which it does not answer. */
    fun notify(method: String, params: JsonElement?) {
        if (stopped != null) return
        send(buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            if (params != null) put("params", params)
        })
    }

    private fun send(message: JsonObject) {
        outbox.trySend(Json.encodeToString(JsonObject.serializer(), message).encodeToByteArray())
    }

    private suspend fun write() {
        for (body in outbox) {
            if (!process.write("Content-Length: ${body.size}\r\n\r\n".encodeToByteArray()) || !process.write(body)) {
                stop("its input closed")
                break
            }
        }
        process.closeInput()
    }

    private fun readErrors() {
        val buffer = ByteArray(4096)
        while (true) {
            val n = process.readErrors(buffer)
            if (n < 0) break
            synchronized(lock) {
                errors.append(buffer.decodeToString(0, n))
                if (errors.length > 8192) errors.deleteRange(0, errors.length - 8192)
            }
        }
    }

    private fun read() {
        val input = Bytes(process)
        try {
            while (true) {
                var length = -1
                // Headers, each ending in \r\n, then an empty line.
                while (true) {
                    val line = input.headerLine() ?: return stop("it ended (exit ${process.waitFor()})${errorTail().let { if (it.isEmpty()) "" else ": $it" }}")
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toIntOrNull() ?: return stop("it wrote a bad header: $line")
                }
                if (length < 0) continue
                val body = input.take(length) ?: return stop("it ended mid-message")
                val message = runCatching { Json.parseToJsonElement(body.decodeToString()).jsonObject }.getOrNull() ?: continue
                handle(message)
            }
        } catch (failure: Throwable) {
            stop("its output could not be read (${failure::class.simpleName}: ${failure.message})")
        }
    }

    private fun handle(message: JsonObject) {
        val id = message["id"]
        val method = (message["method"] as? JsonPrimitive)?.content
        when {
            method != null && id != null && id !is JsonNull -> {
                // A request from the server: answered at once, with null where the client has nothing to give.
                val result = runCatching { onRequest(method, message["params"]) }.getOrNull()
                send(buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("result", result ?: JsonNull)
                })
            }
            method != null -> runCatching { onNotification(method, message["params"]) }
            id != null -> {
                val key = (id as? JsonPrimitive)?.intOrNull ?: return
                val answer = synchronized(lock) { waiting.remove(key) } ?: return
                val error = message["error"] as? JsonObject
                answer.complete(Answer(message["result"], error?.let { (it["message"] as? JsonPrimitive)?.content ?: "error" }))
            }
        }
    }

    private fun stop(why: String) {
        val answers = synchronized(lock) {
            if (stopped != null) return
            stopped = why
            waiting.values.toList().also { waiting.clear() }
        }
        ended.complete(why)
        // The writer writes what is queued (a closing `exit`), then closes its input.
        outbox.close()
        for (answer in answers) answer.complete(null)
    }

    /** Asks the server to shut down and exit, as a client closing does; ends it where it has not within a second. */
    override fun close() {
        val startClose = synchronized(lock) { if (closing) false else { closing = true; true } }
        if (!startClose) return
        if (stopped == null) {
            // Both in order behind what is queued: the server answers `shutdown`, then reads `exit`.
            send(buildJsonObject { put("jsonrpc", "2.0"); put("id", ids.incrementAndGet()); put("method", "shutdown") })
            notify("exit", null)
        }
        stop("closed")
        pipes.launch {
            try {
                // Waited for outside the timeout, which would otherwise wait for the wait itself.
                val wait = pipes.async { process.waitFor() }
                if (withTimeoutOrNull(1_000) { wait.await() } == null) {
                    process.end()
                    wait.await()
                }
                process.close()
            } finally {
                exited.complete(Unit)
            }
        }
    }

    /** The server's output, read in blocks and taken a header line or a body at a time. */
    private class Bytes(private val process: ChildProcess) {
        private val buffer = ByteArray(1 shl 16)
        private var at = 0
        private var end = 0

        private fun fill(): Boolean {
            if (at < end) return true
            val n = process.read(buffer)
            if (n < 0) return false
            at = 0
            end = n
            return true
        }

        fun headerLine(): String? {
            val out = StringBuilder()
            while (true) {
                if (!fill()) return null
                val c = buffer[at++].toInt() and 0xff
                if (c == '\n'.code) return out.toString().trimEnd('\r')
                out.append(c.toChar())
            }
        }

        fun take(length: Int): ByteArray? {
            val body = ByteArray(length)
            var done = 0
            while (done < length) {
                if (!fill()) return null
                val n = minOf(length - done, end - at)
                buffer.copyInto(body, done, at, at + n)
                at += n
                done += n
            }
            return body
        }
    }

    companion object {
        /** A text position as the protocol gives one: its line, and its column in UTF-16 units, as the editor counts them. */
        fun place(position: JsonElement): Place {
            val o = position.jsonObject
            return Place(o["line"]!!.jsonPrimitive.int, o["character"]!!.jsonPrimitive.int)
        }

        fun position(place: Place): JsonObject = buildJsonObject {
            put("line", place.line)
            put("character", place.column)
        }
    }
}
