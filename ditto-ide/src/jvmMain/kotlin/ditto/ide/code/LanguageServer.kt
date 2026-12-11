package ditto.ide.code

import kotlinx.coroutines.CompletableDeferred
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
import java.io.BufferedInputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * A language server (rust-analyzer, clangd) spoken to as VS Code speaks to one: JSON-RPC 2.0 over its standard input
 * and output, each message after a `Content-Length` header (the Language Server Protocol's base protocol). Requests
 * answer through [request]; what the server says unasked (diagnostics, progress) goes to [onNotification]; what it
 * asks of the client is answered by [onRequest], or as "not supported".
 */
class LanguageServer(
    private val process: Process,
    private val name: String,
    private val onNotification: (method: String, params: JsonElement?) -> Unit,
    private val onRequest: (method: String, params: JsonElement?) -> JsonElement? = { _, _ -> null },
) : AutoCloseable {
    private val output: OutputStream = process.outputStream
    private val ids = AtomicInteger()
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<Answer?>>()

    /** Why the server stopped, once it has; null while it runs. */
    @Volatile
    var stopped: String? = null
        private set

    /** Completed with why it stopped, once it has. */
    val ended = CompletableDeferred<String>()

    // What it writes to its standard error, kept short, for saying why it stopped.
    private val errors = StringBuilder()

    // Messages to the server, written in order by one thread, so no caller (the UI thread among them) waits on its pipe.
    private val outbox = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
    private val END = ByteArray(0)

    init {
        Thread({ read() }, "ditto-ide-$name-reader").apply { isDaemon = true; start() }
        Thread({ write() }, "ditto-ide-$name-writer").apply { isDaemon = true; start() }
        Thread({
            runCatching { process.errorStream.bufferedReader().forEachLine { line -> synchronized(errors) { errors.append(line).append('\n'); if (errors.length > 8192) errors.delete(0, errors.length - 8192) } } }
        }, "ditto-ide-$name-errors").apply { isDaemon = true; start() }
    }

    /** The last lines it wrote to its standard error. */
    fun errorTail(): String = synchronized(errors) { errors.toString().trim().lines().takeLast(5).joinToString("\n") }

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
        waiting[id] = answer
        // Stopped as it was asked: answered now, not at the time limit.
        if (stopped != null) { waiting.remove(id); return null }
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
            if (waiting.remove(id) != null) notify("$/cancelRequest", buildJsonObject { put("id", id) })
            throw cancelled
        }
        if (waiting.remove(id) != null && got == null) {
            // Not answered in time: the server is told to stop working on it, as VS Code cancels a request.
            notify("$/cancelRequest", buildJsonObject { put("id", id) })
        }
        return got
    }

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
        outbox.put(Json.encodeToString(JsonObject.serializer(), message).toByteArray(Charsets.UTF_8))
    }

    private fun write() {
        try {
            while (true) {
                val body = outbox.take()
                if (body === END) break
                output.write("Content-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.write(body)
                if (outbox.isEmpty()) output.flush()
            }
            output.close()
        } catch (failure: IOException) {
            stop("its input closed (${failure.message})")
        } catch (failure: InterruptedException) {
            stop("closed")
        }
    }

    private fun read() {
        val input = BufferedInputStream(process.inputStream, 1 shl 16)
        try {
            while (true) {
                var length = -1
                // Headers, each ending in \r\n, then an empty line.
                while (true) {
                    val line = readHeaderLine(input) ?: return stop("it ended (exit ${runCatching { process.waitFor() }.getOrNull()})${errorTail().let { if (it.isEmpty()) "" else ": $it" }}")
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toIntOrNull() ?: return stop("it wrote a bad header: $line")
                }
                if (length < 0) continue
                val body = input.readNBytes(length)
                if (body.size < length) return stop("it ended mid-message")
                val message = runCatching { Json.parseToJsonElement(body.decodeToString()).jsonObject }.getOrNull() ?: continue
                handle(message)
            }
        } catch (failure: IOException) {
            stop("its output closed (${failure.message})")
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
                val answer = waiting.remove(key) ?: return
                val error = message["error"] as? JsonObject
                answer.complete(Answer(message["result"], error?.let { (it["message"] as? JsonPrimitive)?.content ?: "error" }))
            }
        }
    }

    private fun stop(why: String) {
        synchronized(waiting) {
            if (stopped != null) return
            stopped = why
        }
        ended.complete(why)
        // The writer writes what is queued (a closing `exit`), then ends.
        outbox.put(END)
        for (answer in waiting.values) answer.complete(null)
        waiting.clear()
    }

    /** Asks the server to shut down and exit, as a client closing does; ends it where it does not within a second. */
    override fun close() {
        if (stopped == null) {
            runCatching { kotlinx.coroutines.runBlocking { request("shutdown", null, timeoutMillis = 1_000) } }
            notify("exit", null)
        }
        stop("closed")
        if (!process.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
    }

    companion object {
        private fun readHeaderLine(input: BufferedInputStream): String? {
            val out = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return null
                if (c == '\n'.code) return out.toString().trimEnd('\r')
                out.append(c.toChar())
            }
        }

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
