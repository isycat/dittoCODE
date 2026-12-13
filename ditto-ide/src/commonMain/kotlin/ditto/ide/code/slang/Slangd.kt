package ditto.ide.code.slang

import ditto.ide.code.LanguageServer
import ditto.ide.code.Place
import ditto.ide.code.TextChange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import ditto.ide.Disk
import ditto.ide.code.LockedMap
import ditto.ide.code.fileOfUri
import ditto.ide.code.fileUri
import ditto.ide.code.onProgramEnd
import ditto.ide.code.ownProcessId
import ditto.ide.schema.wallClockMillis
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import toolkit.files.FilePath
import toolkit.shell.ChildProcess

/**
 * Slang's problems as VS Code's Slang extension shows them: from slangd, Slang's own language server, the release
 * dittoCODE ships (`ditto.ide.slangd`, as the extension ships one), one server for each project, started in the
 * project's directory, every setting as the extension has it by default. It finds a shader's modules in the project's directories, as it
 * does for VS Code's workspace. Where no slangd ships (a program embedding the IDE module without one), Slang shows none.
 */
object Slangd {
    /** One problem slangd gives: where it is, whether it is an error, and what it says. */
    class Problem(val start: Place, val end: Place, val error: Boolean, val message: String)

    private val servers = LockedMap<FilePath, Server>()
    private val starting = SynchronizedObject()

    /** The settings of VS Code's Slang extension (shader-slang/slang-vscode-extension 2.0.10), as it has them by default. */
    private val DEFAULTS: Map<String, JsonElement> = mapOf(
        "slang.predefinedMacros" to JsonArray(emptyList()),
        "slang.searchInAllWorkspaceDirectories" to JsonPrimitive(true),
        "slang.additionalSearchPaths" to JsonArray(emptyList()),
        "slang.enableCommitCharactersInAutoCompletion" to JsonPrimitive("membersOnly"),
        "slang.format.enableFormatOnType" to JsonPrimitive(true),
        "slang.format.clangFormatLocation" to JsonPrimitive(""),
        "slang.format.clangFormatStyle" to JsonPrimitive("file"),
        "slang.format.clangFormatFallbackStyle" to JsonPrimitive("{BasedOnStyle: Microsoft, BreakBeforeBraces: Allman, ColumnLimit: 0}"),
        "slang.format.allowLineBreakChangesInOnTypeFormatting" to JsonPrimitive(false),
        "slang.format.allowLineBreakChangesInRangeFormatting" to JsonPrimitive(false),
        "slang.inlayHints.deducedTypes" to JsonPrimitive(true),
        "slang.inlayHints.parameterNames" to JsonPrimitive(true),
        "slang.workspaceFlavor" to JsonPrimitive("standard"),
    )

    init {
        // Each server is asked to exit with the IDE; one that does not ends as its input closes with the IDE's process.
        onProgramEnd { closeAll() }
    }

    /** The slangd dittoCODE ships; null where none does. */
    fun command(): String? = Disk.property("ditto.ide.slangd")?.takeIf { Disk.isFile(FilePath.of(it)) }

    /**
     * The server for the project at [root], started as the first of its shaders opens; one that stopped is started
     * again only [RETRY_MILLIS] after it was started. Null where no slangd ships.
     */
    suspend fun start(root: FilePath): Server? = withContext(Dispatchers.IO) {
        val command = command() ?: return@withContext null
        val at = root
        synchronized(starting) {
            val old = servers[at]
            if (old != null && (old.alive || wallClockMillis() - old.startedAt < RETRY_MILLIS)) return@withContext old
            old?.close()
            Server(at, command).also { servers[at] = it }
        }
    }

    const val RETRY_MILLIS = 30_000L

    fun uriOf(file: FilePath): String = fileUri(file)

    fun fileOf(uri: String): FilePath? = fileOfUri(uri)

    /** One slangd, for the project at [root]. */
    class Server internal constructor(val root: FilePath, command: String) : AutoCloseable {
        private val diagnostics = LockedMap<FilePath, MutableStateFlow<List<Problem>>>()
        private val versions = LockedMap<FilePath, Int>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** When it was started, in milliseconds since the epoch. */
        val startedAt = wallClockMillis()

        /** Why it could not start or stopped, where it did. */
        @Volatile
        var failure: String? = null
            private set

        private val server: LanguageServer? = ChildProcess.start(listOf(command), root)?.let { LanguageServer(it, "slangd", ::notified, ::asked) }
            ?: run { failure = "slangd could not be started ($command)"; null }

        private val ready = CompletableDeferred<Boolean>()

        val alive: Boolean get() = server != null && server.stopped == null

        /** Waits until it has stopped (at once where it never ran), and says why. */
        suspend fun ended(): String = server?.ended?.await()?.let { why -> failure ?: "slangd stopped: $why".also { failure = it } } ?: failure ?: "slangd did not start"

        init {
            if (server != null) scope.launch { initialize(server) }
            else ready.complete(false)
        }

        private suspend fun initialize(server: LanguageServer) {
            val answer = run {
                server.request("initialize", buildJsonObject {
                    put("processId", ownProcessId())
                    put("rootUri", uriOf(root))
                    putJsonArray("workspaceFolders") { addJsonObject { put("uri", uriOf(root)); put("name", root.name.ifEmpty { "project" }) } }
                    putJsonObject("clientInfo") { put("name", "dittoCODE") }
                    putJsonObject("capabilities") {
                        putJsonObject("general") { putJsonArray("positionEncodings") { add("utf-16") } }
                        putJsonObject("textDocument") {
                            putJsonObject("publishDiagnostics") { put("relatedInformation", false); put("versionSupport", true) }
                        }
                        putJsonObject("workspace") { put("configuration", true); put("workspaceFolders", true) }
                    }
                }, timeoutMillis = 60_000)
            }
            if (answer == null) {
                failure = "slangd did not start${server.stopped?.let { ": $it" } ?: ""}"
                ready.complete(false)
                return
            }
            server.notify("initialized", buildJsonObject { })
            ready.complete(true)
        }

        /** Waits until it has started; false where it could not. */
        suspend fun started(): Boolean = ready.await() && alive

        // Every setting it asks for (`slang.*`) is answered as VS Code's Slang extension has it by default.
        private fun asked(method: String, params: JsonElement?): JsonElement? = when (method) {
            "workspace/configuration" -> buildJsonArray {
                params?.jsonObject?.get("items")?.jsonArray?.forEach { item ->
                    add(DEFAULTS[(item as? JsonObject)?.get("section")?.jsonPrimitive?.content] ?: JsonNull)
                }
            }
            else -> null
        }

        private fun notified(method: String, params: JsonElement?) {
            if (method != "textDocument/publishDiagnostics" || params == null) return
            val o = params.jsonObject
            val file = fileOf(o["uri"]!!.jsonPrimitive.content) ?: return
            // Published for text since changed: its places are of the old text, and newer ones follow.
            val version = (o["version"] as? JsonPrimitive)?.intOrNull
            if (version != null && version < (versions[file] ?: version)) return
            flowOf(file).value = o["diagnostics"]!!.jsonArray.map { d ->
                val diagnostic = d.jsonObject
                val range = diagnostic["range"]!!.jsonObject
                val severity = (diagnostic["severity"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 1
                Problem(LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!), severity == 1, diagnostic["message"]!!.jsonPrimitive.content)
            }
        }

        private fun flowOf(file: FilePath) = diagnostics.getOrPut(file) { MutableStateFlow(emptyList()) }

        /** The problems last published for [file]. */
        fun problems(file: FilePath): StateFlow<List<Problem>> = flowOf(file)

        /** Tells it [file] is open with [text]; once [started], before any of its changes. */
        fun opened(file: FilePath, text: String) {
            if (!alive) return
            versions[file] = 1
            server!!.notify("textDocument/didOpen", buildJsonObject {
                putJsonObject("textDocument") { put("uri", uriOf(file)); put("languageId", "slang"); put("version", 1); put("text", text) }
            })
        }

        /** Tells it of [change] to open [file], in the text's lines and columns before it, as an incremental change. */
        fun changed(file: FilePath, change: TextChange) {
            val server = server ?: return
            val version = versions.computeIfPresent(file) { v -> v + 1 } ?: return
            server.notify("textDocument/didChange", buildJsonObject {
                putJsonObject("textDocument") { put("uri", uriOf(file)); put("version", version) }
                putJsonArray("contentChanges") {
                    addJsonObject {
                        putJsonObject("range") { put("start", LanguageServer.position(change.start)); put("end", LanguageServer.position(change.oldEnd)) }
                        put("text", change.inserted)
                    }
                }
            })
        }

        fun closed(file: FilePath) {
            if (versions.remove(file) == null) return
            server?.notify("textDocument/didClose", buildJsonObject { putJsonObject("textDocument") { put("uri", uriOf(file)) } })
        }

        override fun close() {
            server?.close()
            scope.cancel()
        }
    }

    /** Stops every server, as the IDE closes. */
    fun closeAll() {
        for (server in servers.values) server.close()
        servers.clear()
    }
}
