package ditto.ide.lsp

import ditto.ide.Disk
import ditto.ide.Inspection
import ditto.ide.ofMarkdown
import ditto.ide.code.LanguageServer
import ditto.ide.code.LockedMap
import ditto.ide.code.Place
import ditto.ide.code.TextChange
import ditto.ide.code.fileOfUri
import ditto.ide.code.fileUri
import ditto.ide.code.ownProcessId
import ditto.ide.schema.wallClockMillis
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import toolkit.files.FilePath
import toolkit.shell.ChildProcess

/** One problem a language server (or the compiler it runs) reports in a file: the [code] is the rule it is of, where it says one. */
class Problem(val start: Place, val end: Place, val error: Boolean, val message: String, val source: String = "", val code: String = "")

/** A place in a file. */
class Location(val file: FilePath, val place: Place)

/** A stretch of a file's text, from [start] to [end]. */
class Span(val file: FilePath, val start: Place, val end: Place)

/** One part of a change a server gives across the project (a rename's), done in its order. */
sealed interface Change {
    /** [edits] to [file]'s text as it stands at this part, none overlapping, each in the text before any of them. */
    class Text(val file: FilePath, val edits: List<Edit>) : Change

    /** The file [from] renamed [to] (a module renamed with its file). */
    class Moved(val from: FilePath, val to: FilePath) : Change
}

/** What a server gave for a change: its parts, or [why] it gave none. */
class Changes(val parts: List<Change>, val why: String?)

/**
 * One completion a server offers: what shows, what it puts in, where the caret goes in it ([caret], the first tab stop
 * of its snippet, selected from [caret] to [caretEnd]), its kind (the protocol's number) and its detail.
 */
class Completion(val label: String, val insert: String, val from: Place?, val to: Place?, val kind: Int, val detail: String, val sortText: String, val caret: Int = insert.length, val caretEnd: Int = caret, val extraEdits: List<Edit> = emptyList(), internal val item: JsonObject? = null)

/**
 * One action a server offers at a place (an assist or a quick fix): its [title], its [kind] (the protocol's, as
 * `quickfix` or `refactor.extract.function`), and whether it is [preferred]. Its edits are worked out as it is chosen
 * ([LanguageServerClient.edits]).
 */
class CodeAction(val title: String, val kind: String, val preferred: Boolean, internal val item: JsonObject) {
    /** Whether it fixes a problem, as the bulb shows. */
    val fix: Boolean get() = kind == "quickfix" || kind.startsWith("quickfix.")
}

/** A use of the name at the caret, from [start] to [end]: [write] where it is written (the protocol's kind 3), else read. */
class Use(val start: Place, val end: Place, val write: Boolean)

/**
 * A hint drawn at [place]: a parameter's name before an argument, as `width:`, or a binding's type after its name, as
 * `: Vec<u8>` ([type]) (the protocol's parameter and type inlay hints).
 */
class Hint(val place: Place, val text: String, val type: Boolean = false)

/**
 * An edit: [text] in place of [from] to [to]. An edit given as a snippet is [text] as it reads, and where the caret goes
 * in it ([stop], the first tab stop's offsets in [text], selected: the name a refactoring has made, to be renamed).
 * Also an edit elsewhere in the file that comes with a completion: the import of a name not yet imported.
 */
class Edit(val from: Place, val to: Place, val text: String, val stop: IntRange? = null)

/** A declaration of a file as `textDocument/documentSymbol` gives it, the declarations in it as its [children]. */
class Outline(val name: String, val detail: String?, val kind: Int, val at: Place, val start: Place, val end: Place, val children: List<Outline>)

/** A declaration `workspace/symbol` found: its name, its kind (the protocol's SymbolKind), what holds it and where its name is. */
class Symbol(val name: String, val kind: Int, val container: String?, val file: FilePath, val place: Place)

/**
 * A snippet (the protocol's syntax: `$1`, `${1:text}`, `${1|a,b|}`, `$0`) read as the text it puts in, with the first
 * tab stop ($1 before $2, $0 last) as the caret and its text selected. Escaped `\$`, `\}` and `\\` are kept.
 */
fun snippet(text: String): Triple<String, Int, Int> {
    val out = StringBuilder()
    val stops = HashMap<Int, IntRange>()
    fun stop(n: Int, from: Int) { if (n !in stops) stops[n] = from until out.length }
    var i = 0
    fun read(endsAt: Char?) {
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < text.length && text[i + 1] in "$}\\,|" -> { out.append(text[i + 1]); i += 2 }
                endsAt != null && c == endsAt -> return
                c == '$' && i + 1 < text.length && text[i + 1].isDigit() -> {
                    var j = i + 1
                    while (j < text.length && text[j].isDigit()) j++
                    stop(text.substring(i + 1, j).toInt(), out.length)
                    i = j
                }
                c == '$' && text.startsWith("{", i + 1) && i + 2 < text.length && text[i + 2].isDigit() -> {
                    var j = i + 2
                    while (j < text.length && text[j].isDigit()) j++
                    val n = text.substring(i + 2, j).toInt()
                    val from = out.length
                    when (text.getOrNull(j)) {
                        ':' -> { i = j + 1; read('}'); i++ }
                        '|' -> {
                            val end = text.indexOf("|}", j + 1).takeIf { it >= 0 } ?: text.length
                            out.append(text.substring(j + 1, end).substringBefore(','))
                            i = minOf(end + 2, text.length)
                        }
                        else -> i = j + 1
                    }
                    stop(n, from)
                }
                else -> { out.append(c); i++ }
            }
        }
    }
    read(null)
    val first = stops.keys.filter { it > 0 }.minOrNull() ?: 0
    val range = stops[first] ?: (out.length until out.length)
    return Triple(out.toString(), range.first, range.last + 1)
}

/** Markdown as a server's hover writes it, read as plain text: code fences and rules dropped, the text kept. */
fun plainText(markdown: String): String = markdown.lines()
    .filterNot { it.trim().startsWith("```") || it.trim() == "---" }
    .joinToString("\n")
    .replace(Regex("\\n{3,}"), "\n\n")
    .trim()

/**
 * A kind of language server ([LanguageServerClient]): which program it is and how it is started for a project, and
 * what the editor tells it, as the language's VS Code extension starts and configures it.
 */
interface ServerKind {
    /** Its name, to say ("rust-analyzer", "gopls"). */
    val name: String

    /** The protocol's language id of [file] (`rust`, `go`), as its `textDocument/didOpen` names it. */
    fun languageId(file: FilePath): String

    /**
     * The command that starts it for the project at [root], its program by path or by bare name (found on the `PATH`, as
     * a terminal finds it); null where it is not installed ([notInstalled] says so).
     */
    fun command(root: FilePath): List<String>?

    /** Why it cannot run where [command] finds none. */
    val notInstalled: String get() = "$name is not installed"

    /** The variables it is started with beside the program's own. */
    fun environment(root: FilePath): Map<String, String> = emptyMap()

    /** What `initialize` gives it as its `initializationOptions`; null for none. */
    val initializationOptions: JsonElement? get() = null

    /** The settings it is given for [section] when it asks (`workspace/configuration`); JSON null for those it keeps as its own. */
    fun settings(section: String?): JsonElement = JsonNull

    /** What the client says it takes beyond the protocol (`capabilities.experimental`); null for nothing. */
    val experimental: JsonObject? get() = null

    /** Whether its own problems are asked of it (`textDocument/diagnostic`) where it answers that, as VS Code's client asks; else only those it publishes show. */
    val asksProblems: Boolean get() = true

    /** Whether it says itself when it has read the project (rust-analyzer's `experimental/serverStatus`); else it has once it has started. */
    val reportsLoading: Boolean get() = false

    /** The semantic token types and modifiers the client knows: the protocol's, and those the language's extension adds. */
    val semanticTypes: List<String> get() = PROTOCOL_SEMANTIC_TYPES
    val semanticModifiers: List<String> get() = PROTOCOL_SEMANTIC_MODIFIERS

    /** The language its semantic tokens are styled as ([ditto.ide.code.SemanticTokenClasses]). */
    val semanticLanguage: String get() = name

    companion object {
        /** The semantic token types the protocol names (LSP 3.17). */
        val PROTOCOL_SEMANTIC_TYPES = listOf(
            "namespace", "type", "class", "enum", "interface", "struct", "typeParameter", "parameter", "variable", "property",
            "enumMember", "event", "function", "method", "macro", "keyword", "modifier", "comment", "string", "number", "regexp",
            "operator", "decorator", "label",
        )

        /** The semantic token modifiers the protocol names (LSP 3.17). */
        val PROTOCOL_SEMANTIC_MODIFIERS = listOf(
            "declaration", "definition", "readonly", "static", "deprecated", "abstract", "async", "modification", "documentation",
            "defaultLibrary",
        )
    }
}

/**
 * A language server for one project, spoken to as VS Code's client speaks to one: started in the project's directory as
 * a terminal there would start it ([ServerKind]), told of each open file and each change to it, its problems shown as
 * it publishes them and as they are asked of it (LSP 3.17's `textDocument/diagnostic`, where it answers that), and
 * hover, definition, references, completion and the rest asked of it as they are wanted.
 */
open class LanguageServerClient(val root: FilePath, val kind: ServerKind) : AutoCloseable {
    /**
     * Where [root] is with every link followed. A server follows them itself (cargo and slangd do), and takes a file told
     * to it through a link for another than the one it read: it hears of the files here by their real paths, and what it
     * says of them is said of [root]'s.
     */
    private val realRoot = Disk.realPath(root)

    private val diagnostics = LockedMap<FilePath, MutableStateFlow<List<Problem>>>()

    /** The version of each open file's text, as last told to it. */
    protected val versions = LockedMap<FilePath, Int>()

    // Its own problems (its reading of the text), asked of it for each open file, and those it publishes: a file shows both.
    protected val own = LockedMap<FilePath, List<Problem>>()
    protected val published = LockedMap<FilePath, List<Problem>>()

    // The ask under way for each file, replaced by the next as the text changes.
    private val asking = LockedMap<FilePath, Job>()

    // How many completions are being answered: what nobody waits for is asked once they are ([completed]).
    private val completing = MutableStateFlow(0)
    protected val scope = CoroutineScope(SupervisorJob() + ditto.ide.ioDispatcher)

    // What passed between it and the editor lately, each with its time from the start: said where a test of it fails.
    private val notes = ArrayDeque<String>()
    private val notesLock = SynchronizedObject()

    protected fun note(what: String) = synchronized(notesLock) {
        notes.addLast("${wallClockMillis() - startedAt} ms $what")
        if (notes.size > 64) notes.removeFirst()
    }

    /** The last of what passed between it and the editor (starts, statuses, problems, saves), oldest first. */
    fun notes(): String = synchronized(notesLock) { notes.joinToString("\n") }

    /** When it was started, in milliseconds since the epoch. */
    val startedAt = wallClockMillis()

    /** Why it could not start or stopped, where it did. */
    @Volatile
    var failure: String? = null
        protected set

    /** Whether the server is on this computer to start. */
    var installed = true
        private set

    /** The server itself; null where it could not be started. */
    protected val server: LanguageServer? = run {
        val command = kind.command(root)
        installed = command != null
        if (command == null) {
            failure = kind.notInstalled
            null
        } else {
            // A bare name is found as a terminal finds it, on the PATH.
            val program = command.first().let { if ('/' in it || '\\' in it) it else ditto.ide.code.Programs.tool(it) }
            val process = ChildProcess.start(listOf(program) + command.drop(1), realRoot, kind.environment(root))
            if (process == null) {
                failure = "${kind.name} could not be started (${command.joinToString(" ")})"
                null
            } else LanguageServer(process, kind.name, ::notified, ::asked)
        }
    }

    private val ready = CompletableDeferred<Boolean>()

    /**
     * Whether it has read the project and has nothing left to load: as it says so where it does ([ServerKind.reportsLoading]),
     * else once it has started. Until then hover, definition and completion can answer nothing.
     */
    val loaded = MutableStateFlow(false)

    // Whether it answers `textDocument/diagnostic` (its `diagnosticProvider`), as it said as it started.
    @Volatile
    private var pulls = false

    // The semantic token types and modifiers its tokens are numbered by (its legend), as it answered initialize.
    @Volatile private var semanticTypes: List<String> = emptyList()
    @Volatile private var semanticModifiers: List<String> = emptyList()

    /** When it last showed problems, in milliseconds since the epoch; 0 before any. */
    @Volatile
    var lastPublished = 0L
        private set

    val alive: Boolean get() = server != null && server.stopped == null

    /** Waits until it has stopped (at once where it never ran), and says why. */
    suspend fun ended(): String = server?.ended?.await()?.let { why -> failure ?: "${kind.name} stopped: $why".also { failure = it } } ?: failure ?: "${kind.name} did not start"

    /** Starts talking to it; called once, by whoever made it, after its own construction. */
    fun begin() {
        if (server != null) scope.launch { initialize(server) }
        else ready.complete(false)
    }

    private suspend fun initialize(server: LanguageServer) {
        val answer = server.request("initialize", buildJsonObject {
            put("processId", ownProcessId())
            put("rootUri", uriOf(root))
            putJsonArray("workspaceFolders") { addJsonObject { put("uri", uriOf(root)); put("name", root.name.ifEmpty { "workspace" }) } }
            putJsonObject("clientInfo") { put("name", "dittoCODE") }
            kind.initializationOptions?.let { put("initializationOptions", it) }
            putJsonObject("capabilities") {
                putJsonObject("general") { putJsonArray("positionEncodings") { add("utf-16") } }
                putJsonObject("textDocument") {
                    putJsonObject("synchronization") { put("didSave", true) }
                    putJsonObject("hover") { putJsonArray("contentFormat") { add("markdown"); add("plaintext") } }
                    putJsonObject("definition") { put("linkSupport", false) }
                    putJsonObject("implementation") { put("linkSupport", false) }
                    putJsonObject("documentSymbol") { put("hierarchicalDocumentSymbolSupport", true) }
                    putJsonObject("signatureHelp") {
                        putJsonObject("signatureInformation") {
                            putJsonObject("parameterInformation") { put("labelOffsetSupport", true) }
                            put("activeParameterSupport", true)
                        }
                    }
                    putJsonObject("rename") { put("prepareSupport", true) }
                    // As VS Code asks: whole files, the grammar's tokens (comments, strings, keywords) left to it.
                    putJsonObject("semanticTokens") {
                        put("dynamicRegistration", false)
                        putJsonObject("requests") { put("range", false); put("full", true) }
                        putJsonArray("tokenTypes") { for (type in kind.semanticTypes) add(type) }
                        putJsonArray("tokenModifiers") { for (modifier in kind.semanticModifiers) add(modifier) }
                        putJsonArray("formats") { add("relative") }
                        put("overlappingTokenSupport", false)
                        put("multilineTokenSupport", false)
                        put("augmentsSyntaxTokens", true)
                    }
                    putJsonObject("completion") {
                        putJsonObject("completionItem") {
                            put("snippetSupport", true)
                            put("labelDetailsSupport", true)
                            // Edits elsewhere are asked for as an item is chosen, which turns on items not yet imported.
                            putJsonObject("resolveSupport") { putJsonArray("properties") { add("additionalTextEdits") } }
                        }
                        put("contextSupport", true)
                    }
                    // Assists and fixes are listed without their edits, which are asked for as one is chosen, as VS Code asks.
                    putJsonObject("codeAction") {
                        put("dataSupport", true)
                        put("isPreferredSupport", true)
                        putJsonObject("resolveSupport") { putJsonArray("properties") { add("edit") } }
                        putJsonObject("codeActionLiteralSupport") {
                            putJsonObject("codeActionKind") {
                                putJsonArray("valueSet") { for (kind in CODE_ACTION_KINDS) add(kind) }
                            }
                        }
                    }
                    putJsonObject("formatting") { put("dynamicRegistration", false) }
                    putJsonObject("inlayHint") { put("dynamicRegistration", false) }
                    putJsonObject("codeLens") { put("dynamicRegistration", false) }
                    putJsonObject("publishDiagnostics") { put("relatedInformation", false); put("versionSupport", true) }
                    // Its own problems are asked for, as VS Code's client asks: then a file opened before the project
                    // loaded gets them once it has, at its refresh, which a published file never did.
                    putJsonObject("diagnostic") { put("dynamicRegistration", false); put("relatedDocumentSupport", false) }
                }
                putJsonObject("workspace") {
                    // A rename's edits come in order with the files it renames (a module's), as VS Code takes them.
                    putJsonObject("workspaceEdit") {
                        put("documentChanges", true)
                        putJsonArray("resourceOperations") { add("rename") }
                    }
                    put("configuration", true)
                    put("workspaceFolders", true)
                    putJsonObject("diagnostics") { put("refreshSupport", true) }
                    putJsonObject("inlayHint") { put("refreshSupport", true) }
                    putJsonObject("codeLens") { put("refreshSupport", true) }
                    putJsonObject("semanticTokens") { put("refreshSupport", true) }
                }
                putJsonObject("window") { put("workDoneProgress", true) }
                kind.experimental?.let { put("experimental", it) }
            }
        }, timeoutMillis = 60_000)
        if (answer == null) {
            failure = "${kind.name} did not start${server.stopped?.let { ": $it" } ?: ""}"
            ready.complete(false)
            return
        }
        val capabilities = (answer as? JsonObject)?.get("capabilities") as? JsonObject
        pulls = kind.asksProblems && capabilities?.get("diagnosticProvider").let { it != null && it !is JsonNull }
        (capabilities?.get("semanticTokensProvider") as? JsonObject)?.get("legend")?.let { it as? JsonObject }?.let { legend ->
            semanticTypes = (legend["tokenTypes"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
            semanticModifiers = (legend["tokenModifiers"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
        }
        server.notify("initialized", buildJsonObject { })
        if (!kind.reportsLoading) loaded.value = true
        ready.complete(true)
    }

    /** Waits until it has started; false where it could not. */
    suspend fun started(): Boolean = ready.await() && alive

    /** What it says unasked; a kind's own notices are taken by an override, which passes on the rest. */
    protected open fun notified(method: String, params: JsonElement?) {
        if (method != "textDocument/publishDiagnostics" || params == null) return
        val o = params.jsonObject
        val file = fileOf(o["uri"]!!.jsonPrimitive.content) ?: return
        // Published for text since changed: its places are of the old text, and newer ones follow.
        val version = (o["version"] as? JsonPrimitive)?.intOrNull
        if (version != null && version < (versions[file] ?: version)) { note("problems ${file.name} v$version dropped: text is v${versions[file]}"); return }
        val sources = o["diagnostics"]!!.jsonArray.mapNotNull { (it.jsonObject["source"] as? JsonPrimitive)?.content }.distinct()
        val found = problemsOf(o["diagnostics"]!!.jsonArray)
        note("problems ${file.name} v$version: ${found.count { it.error }} errors, ${found.size - found.count { it.error }} others${if (sources.isEmpty()) "" else " from " + sources.joinToString()}")
        published[file] = found
        show(file)
    }

    protected fun problemsOf(items: JsonArray): List<Problem> = items.map { d ->
        val diagnostic = d.jsonObject
        val range = diagnostic["range"]!!.jsonObject
        val severity = (diagnostic["severity"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 1
        Problem(LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!), severity == 1, diagnostic["message"]!!.jsonPrimitive.content, (diagnostic["source"] as? JsonPrimitive)?.content.orEmpty(), (diagnostic["code"] as? JsonPrimitive)?.contentOrNull.orEmpty())
    }

    /** [file]'s problems as shown: by default those it publishes and those it gives when asked, as VS Code shows both. */
    protected open fun shown(file: FilePath): List<Problem> = own[file].orEmpty() + published[file].orEmpty()

    /** Shows [file]'s problems as they now stand. */
    protected fun show(file: FilePath) {
        val shown = shown(file)
        lastPublished = wallClockMillis()
        flowOf(file).value = shown
    }

    /**
     * Asks for open [file]'s own problems, for its text as it is now, [after] a pause in which a further edit asks again
     * instead. An answer for a text since changed is dropped: the ask the change made answers for the new text.
     */
    protected fun ask(file: FilePath, after: Long = 0) {
        val server = server ?: return
        asking.put(file, scope.launch {
            if (after > 0) delay(after)
            if (!started() || !pulls) return@launch
            completed()
            val version = versions[file] ?: return@launch
            val answer = server.request("textDocument/diagnostic", buildJsonObject { put("textDocument", document(file)) }) as? JsonObject ?: return@launch
            if (versions[file] != version) return@launch
            val items = (answer["items"] as? JsonArray) ?: return@launch
            val found = problemsOf(items)
            note("asked ${file.name} v$version: ${found.count { it.error }} errors, ${found.size - found.count { it.error }} others")
            own[file] = found
            show(file)
        })?.cancel()
    }

    /** Counts the times it said its hints changed (the project loaded, a build script ran): they are asked for again. */
    val hintsRefreshed = MutableStateFlow(0)

    /** Counts the times it said its lenses changed: the counts are asked for again. */
    val lensesRefreshed = MutableStateFlow(0)

    /** Counts the times it said its semantic tokens changed for reasons other than an edit (the project loaded). */
    val semanticRefreshes = MutableStateFlow(0)

    private fun asked(method: String, params: JsonElement?): JsonElement? = when (method) {
        "workspace/inlayHint/refresh" -> { hintsRefreshed.value += 1; JsonNull }
        "workspace/codeLens/refresh" -> { lensesRefreshed.value += 1; JsonNull }
        // Its reading changed (the project loaded, a build script ran): every open file asked again.
        "workspace/diagnostic/refresh" -> { for (file in versions.keys) ask(file); JsonNull }
        "workspace/semanticTokens/refresh" -> { semanticRefreshes.value++; JsonNull }
        "workspace/configuration" -> buildJsonArray {
            params?.jsonObject?.get("items")?.jsonArray?.forEach { item ->
                add(kind.settings((item as? JsonObject)?.get("section")?.jsonPrimitive?.contentOrNull))
            }
        }
        else -> null
    }

    private fun flowOf(file: FilePath) = diagnostics.getOrPut(file) { MutableStateFlow(emptyList()) }

    /** The problems last shown for [file]. */
    fun problems(file: FilePath): StateFlow<List<Problem>> = flowOf(file)

    protected fun document(file: FilePath) = buildJsonObject { put("uri", uriOf(file)) }

    protected fun at(file: FilePath, place: Place) = buildJsonObject {
        put("textDocument", document(file))
        put("position", LanguageServer.position(place))
    }

    /** Tells it [file] is open with [text]; once [started], before any of its changes. */
    open fun opened(file: FilePath, text: String) {
        if (!alive) return
        versions[file] = 1
        note("opened ${file.name}")
        server!!.notify("textDocument/didOpen", buildJsonObject {
            putJsonObject("textDocument") { put("uri", uriOf(file)); put("languageId", kind.languageId(file)); put("version", 1); put("text", text) }
        })
        ask(file)
    }

    /** Tells it of [change] to open [file], in the text's lines and columns before it, as an incremental change. */
    open fun changed(file: FilePath, change: TextChange) {
        val server = server ?: return
        val version = versions.computeIfPresent(file) { v -> v + 1 } ?: return
        note("changed ${file.name} v$version")
        server.notify("textDocument/didChange", buildJsonObject {
            putJsonObject("textDocument") { put("uri", uriOf(file)); put("version", version) }
            putJsonArray("contentChanges") {
                addJsonObject {
                    putJsonObject("range") { put("start", LanguageServer.position(change.start)); put("end", LanguageServer.position(change.oldEnd)) }
                    put("text", change.inserted)
                }
            }
        })
        ask(file, ASK_PAUSE_MILLIS)
    }

    /** Tells it [file] was saved. */
    open fun saved(file: FilePath) {
        if (!versions.containsKey(file)) return
        note("saved ${file.name}")
        server?.notify("textDocument/didSave", buildJsonObject { put("textDocument", document(file)) })
    }

    open fun closed(file: FilePath) {
        if (versions.remove(file) == null) return
        asking.remove(file)?.cancel()
        own.remove(file)
        published.remove(file)
        note("closed ${file.name}")
        server?.notify("textDocument/didClose", buildJsonObject { put("textDocument", document(file)) })
    }

    /** One open file followed by one or more editor views sharing [buffer]. */
    private class Followed(
        val buffer: ditto.ide.code.TextBuffer,
        val listening: AutoCloseable,
        var count: Int = 1,
        var lastSaved: Any? = null,
    )

    private val followedLock = SynchronizedObject()
    private val followed = HashMap<FilePath, Followed>()

    /** One view's hold on a file followed on this server ([follow]). */
    class FollowedFile internal constructor(
        private val onSave: (Any) -> Unit,
        private val onClose: () -> Boolean,
    ) : AutoCloseable {
        private var released = false

        /** Tells the server the file was saved for [token] once across all views sharing it. */
        fun saved(token: Any) = onSave(token)

        /** Releases this view's hold; returns whether this was the last view and the file was closed on the server. */
        fun release(): Boolean {
            if (released) return false
            released = true
            return onClose()
        }

        override fun close() {
            release()
        }
    }

    /**
     * Follows [file] held in [buffer] for one editor view: the first view sends `didOpen` and listens for edits on
     * [buffer]; additional split views sharing [buffer] reuse that open document without duplicating `didOpen`,
     * `didChange`, `didSave` or premature `didClose`; releasing the last view detaches the listener and sends `didClose`.
     */
    fun follow(file: FilePath, buffer: ditto.ide.code.TextBuffer): FollowedFile {
        val entry = synchronized(followedLock) {
            val existing = followed[file]
            if (existing != null && existing.buffer === buffer) {
                existing.count++
                existing
            } else {
                if (existing != null) {
                    existing.listening.close()
                    closed(file)
                }
                opened(file, buffer.text)
                val listening = buffer.listen { change -> changed(file, change) }
                Followed(buffer, listening).also { followed[file] = it }
            }
        }
        return FollowedFile(
            onSave = { token ->
                val notify = synchronized(followedLock) {
                    if (followed[file] === entry && entry.lastSaved !== token) {
                        entry.lastSaved = token
                        true
                    } else false
                }
                if (notify) saved(file)
            },
            onClose = {
                var closeLast = false
                synchronized(followedLock) {
                    if (followed[file] === entry) {
                        entry.count--
                        if (entry.count <= 0) {
                            followed.remove(file)
                            entry.listening.close()
                            closeLast = true
                        }
                    }
                }
                if (closeLast) closed(file)
                closeLast
            },
        )
    }

    /**
     * Waits until no completion is being answered. An edit has the counts, the colours, the hints, the uses at the caret and
     * the bulb's actions all asked for again: asked beside a completion they share the server's threads with it, and the
     * list the typist waits for comes later.
     */
    protected suspend fun completed() {
        completing.first { it == 0 }
    }

    // Reads an answer into what the editor shows, away from the asker's thread: the interface asks, and a whole file's
    // tokens or hints take longer to read than a frame lasts.
    private suspend fun <T> decoded(read: () -> T): T = withContext(Dispatchers.Default) { read() }

    /** What it says of the name at [place]; null where it says nothing. */
    suspend fun inspect(file: FilePath, place: Place): Inspection? = said(file, place)?.let { Inspection.ofMarkdown(it) }

    /** What it says of the name at [place], as plain text: its signature and documentation. */
    suspend fun hover(file: FilePath, place: Place): String? = said(file, place)?.let(::plainText)?.takeIf { it.isNotBlank() }

    // What it says of the name at [place], in Markdown.
    private suspend fun said(file: FilePath, place: Place): String? {
        if (!started()) return null
        val answer = server!!.request("textDocument/hover", at(file, place)) as? JsonObject ?: return null
        val contents = answer["contents"] ?: return null
        return when (contents) {
            is JsonObject -> contents["value"]?.jsonPrimitive?.content
            is JsonArray -> contents.joinToString("\n\n") { (it as? JsonObject)?.get("value")?.jsonPrimitive?.content ?: it.jsonPrimitive.content }
            is JsonPrimitive -> contents.content
        }
    }

    /** Where the name at [place] is declared; null where it knows of no declaration. */
    suspend fun definition(file: FilePath, place: Place): Location? {
        if (!started()) return null
        val answer = server!!.request("textDocument/definition", at(file, place)) ?: return null
        val first = when (answer) {
            is JsonArray -> answer.firstOrNull()?.jsonObject
            is JsonObject -> answer
            else -> null
        } ?: return null
        val uri = (first["uri"] ?: first["targetUri"])?.jsonPrimitive?.content ?: return null
        val range = (first["range"] ?: first["targetSelectionRange"])?.jsonObject ?: return null
        return Location(fileOf(uri) ?: return null, LanguageServer.place(range["start"]!!))
    }

    /** Where the name at [place] is used across the project, with its declaration where [declaration]; empty where it finds none. */
    open suspend fun references(file: FilePath, place: Place, declaration: Boolean = false): List<Span> {
        if (!started()) return emptyList()
        val asked = buildJsonObject {
            put("textDocument", document(file))
            put("position", LanguageServer.position(place))
            putJsonObject("context") { put("includeDeclaration", declaration) }
        }
        val answer = server!!.request("textDocument/references", asked) as? JsonArray ?: return emptyList()
        return decoded { spansOf(answer) }
    }

    private fun spansOf(items: JsonArray): List<Span> = items.mapNotNull { item ->
        val o = item as? JsonObject ?: return@mapNotNull null
        val range = o["range"]?.jsonObject ?: return@mapNotNull null
        Span(fileOf(o["uri"]?.jsonPrimitive?.content ?: return@mapNotNull null) ?: return@mapNotNull null, LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!))
    }

    /**
     * What the call round [place] can be given (`textDocument/signatureHelp`), as Parameter Info shows it: each
     * signature's parameters alone (`x: i32, y: i32`), as IntelliJ shows a call's, the one at the caret marked; null
     * where the place is in no call.
     */
    suspend fun parameterInfo(file: FilePath, place: Place): ditto.ide.ParameterInfo? {
        if (!started()) return null
        val answer = server!!.request("textDocument/signatureHelp", at(file, place)) as? JsonObject ?: return null
        val signatures = (answer["signatures"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        if (signatures.isEmpty()) return null
        val chosen = (answer["activeSignature"] as? JsonPrimitive)?.intOrNull ?: 0
        val outerActive = (answer["activeParameter"] as? JsonPrimitive)?.intOrNull ?: 0
        return ditto.ide.ParameterInfo(signatures.map { signature ->
            val label = signature["label"]?.jsonPrimitive?.content.orEmpty()
            val ranges = (signature["parameters"] as? JsonArray).orEmpty().mapNotNull { parameter ->
                when (val at = (parameter as? JsonObject)?.get("label")) {
                    is JsonArray -> at[0].jsonPrimitive.int until at[1].jsonPrimitive.int
                    is JsonPrimitive -> label.indexOf(at.content).takeIf { it >= 0 }?.let { it until it + at.content.length }
                    else -> null
                }
            }
            val active = (signature["activeParameter"] as? JsonPrimitive)?.intOrNull ?: outerActive
            if (ranges.isEmpty()) ditto.ide.ParameterInfo.Signature("", emptyList(), -1)
            else {
                // The parameters alone, from the first's start to the last's end.
                val from = ranges.first().first
                ditto.ide.ParameterInfo.Signature(label.substring(from, ranges.last().last + 1), ranges.map { (it.first - from)..(it.last - from) }, active)
            }
        }, chosen.coerceIn(0, signatures.lastIndex))
    }

    /**
     * The implementations of what the name at [place] stands for (`textDocument/implementation`), as VS Code's Go to
     * Implementations lists them, each by its name.
     */
    suspend fun implementations(file: FilePath, place: Place): List<Span> {
        if (!started()) return emptyList()
        val items = when (val answer = server!!.request("textDocument/implementation", at(file, place))) {
            is JsonArray -> answer
            is JsonObject -> JsonArray(listOf(answer))
            else -> return emptyList()
        }
        return decoded { spansOf(items) }
    }

    /** [file]'s declarations as a tree (`textDocument/documentSymbol`), as VS Code's outline shows them. */
    suspend fun outline(file: FilePath): List<Outline> {
        if (!started()) return emptyList()
        val answer = server!!.request("textDocument/documentSymbol", buildJsonObject { putJsonObject("textDocument") { put("uri", uriOf(file)) } }) as? JsonArray ?: return emptyList()
        fun of(item: JsonElement): Outline? {
            val o = item as? JsonObject ?: return null
            // A flat SymbolInformation (an older server's answer): its location's range.
            val range = (o["range"] ?: (o["location"] as? JsonObject)?.get("range")) as? JsonObject ?: return null
            val selection = o["selectionRange"] as? JsonObject ?: range
            return Outline(
                o["name"]?.jsonPrimitive?.content ?: return null, (o["detail"] as? JsonPrimitive)?.contentOrNull, o["kind"]?.jsonPrimitive?.intOrNull ?: 0,
                LanguageServer.place(selection["start"]!!), LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!),
                (o["children"] as? JsonArray)?.mapNotNull(::of).orEmpty(),
            )
        }
        return decoded { answer.mapNotNull(::of) }
    }

    /** The project's declarations whose names match [query], as the server's own search finds them (`workspace/symbol`). */
    suspend fun symbols(query: String): List<Symbol> {
        if (!started()) return emptyList()
        val answer = server!!.request("workspace/symbol", buildJsonObject { put("query", query) }) as? JsonArray ?: return emptyList()
        return decoded {
            answer.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                val location = o["location"] as? JsonObject ?: return@mapNotNull null
                val range = location["range"] as? JsonObject ?: return@mapNotNull null
                val file = fileOf(location["uri"]?.jsonPrimitive?.content ?: return@mapNotNull null) ?: return@mapNotNull null
                Symbol(
                    o["name"]?.jsonPrimitive?.content ?: return@mapNotNull null, o["kind"]?.jsonPrimitive?.intOrNull ?: 0,
                    (o["containerName"] as? JsonPrimitive)?.contentOrNull, file, LanguageServer.place(range["start"]!!),
                )
            }
        }
    }

    /** Why the name at [place] cannot be renamed, as the server says it (`textDocument/prepareRename`); null where it can. */
    suspend fun cannotRename(file: FilePath, place: Place): String? {
        if (!started()) return failure ?: "${kind.name} is not running"
        val answer = server!!.ask("textDocument/prepareRename", at(file, place)) ?: return "${kind.name} gave no answer"
        return answer.error ?: if (answer.result == null || answer.result is JsonNull) "it names nothing ${kind.name} can rename" else null
    }

    /** The edits renaming what the name at [place] stands for to [newName] across the project, its files renamed with it (`textDocument/rename`). */
    open suspend fun rename(file: FilePath, place: Place, newName: String): Changes {
        if (!started()) return Changes(emptyList(), failure ?: "${kind.name} is not running")
        val asked = buildJsonObject {
            put("textDocument", document(file))
            put("position", LanguageServer.position(place))
            put("newName", newName)
        }
        val answer = server!!.ask("textDocument/rename", asked, timeoutMillis = 60_000) ?: return Changes(emptyList(), "${kind.name} gave no answer")
        answer.error?.let { return Changes(emptyList(), it) }
        val edit = answer.result as? JsonObject ?: return Changes(emptyList(), "${kind.name} found nothing to rename")
        return Changes(changesOf(edit), null)
    }

    // A text edit as the server gives it: plain, or (insertTextFormat 2) a snippet, read as the text it puts in and its first tab stop.
    private fun snippetEdit(o: JsonObject, r: JsonObject): Edit {
        val text = o["newText"]!!.jsonPrimitive.content
        val from = LanguageServer.place(r["start"]!!)
        val to = LanguageServer.place(r["end"]!!)
        if ((o["insertTextFormat"] as? JsonPrimitive)?.intOrNull != 2) return Edit(from, to, text)
        val (plain, stopFrom, stopTo) = snippet(text)
        return Edit(from, to, plain, stopFrom until stopTo)
    }

    // A WorkspaceEdit's parts in order: its documentChanges (edits and renames), or its changes (edits alone).
    private fun changesOf(edit: JsonObject): List<Change> {
        fun editsOf(items: JsonArray) = items.map { e ->
            val o = e.jsonObject
            val r = o["range"]!!.jsonObject
            snippetEdit(o, r)
        }
        (edit["documentChanges"] as? JsonArray)?.let { parts ->
            return parts.mapNotNull { part ->
                val o = part as? JsonObject ?: return@mapNotNull null
                when (o["kind"]?.jsonPrimitive?.content) {
                    "rename" -> Change.Moved(fileOf(o["oldUri"]!!.jsonPrimitive.content) ?: return@mapNotNull null, fileOf(o["newUri"]!!.jsonPrimitive.content) ?: return@mapNotNull null)
                    null -> Change.Text(
                        fileOf(o["textDocument"]!!.jsonObject["uri"]!!.jsonPrimitive.content) ?: return@mapNotNull null,
                        editsOf(o["edits"]?.jsonArray ?: return@mapNotNull null),
                    )
                    // Files made or deleted: none that a rename gives, and asked for by no capability.
                    else -> null
                }
            }
        }
        return (edit["changes"] as? JsonObject).orEmpty().mapNotNull { (uri, edits) -> Change.Text(fileOf(uri) ?: return@mapNotNull null, editsOf(edits.jsonArray)) }
    }

    /**
     * The uses in [file] of what the name at [place] stands for, the declaration among them (`textDocument/documentHighlight`);
     * null where it gave no answer or the caret is on no name.
     */
    suspend fun uses(file: FilePath, place: Place): List<Use>? {
        if (!started()) return null
        completed()
        val answer = server!!.request("textDocument/documentHighlight", at(file, place)) as? JsonArray
        note("uses ${file.name} $place: ${answer?.size ?: "none"}")
        if (answer == null) return null
        return decoded {
            answer.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                val range = o["range"]?.jsonObject ?: return@mapNotNull null
                Use(LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!), (o["kind"] as? JsonPrimitive)?.intOrNull == 3)
            }
        }
    }

    /**
     * The names it shows before the arguments and the types after the bindings in [file] from [from] to [to]
     * (`textDocument/inlayHint`, those of the parameter and type kinds), in order; null where it gave no answer. The
     * label is as it draws it: a name ended by a colon (`width:`), a type begun by one (`: u32`).
     */
    suspend fun hints(file: FilePath, from: Place, to: Place): List<Hint>? {
        if (!started()) return null
        val asked = buildJsonObject {
            put("textDocument", document(file))
            putJsonObject("range") { put("start", LanguageServer.position(from)); put("end", LanguageServer.position(to)) }
        }
        completed()
        val answer = server!!.request("textDocument/inlayHint", asked) as? JsonArray ?: return null
        return decoded {
            answer.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                val kind = (o["kind"] as? JsonPrimitive)?.intOrNull
                if (kind != 1 && kind != 2) return@mapNotNull null
                val label = when (val l = o["label"]) {
                    is JsonPrimitive -> l.content
                    is JsonArray -> l.joinToString("") { (it as? JsonObject)?.get("value")?.jsonPrimitive?.contentOrNull.orEmpty() }
                    else -> return@mapNotNull null
                }.trim()
                if (kind == 1) Hint(LanguageServer.place(o["position"]!!), if (label.startsWith(":")) label else ": $label", type = true)
                else Hint(LanguageServer.place(o["position"]!!), if (label.endsWith(":")) label else "$label:")
            }
        }
    }

    /**
     * The actions it offers for the text from [from] to [to] of [file] (the caret where they are equal), in its own order:
     * assists, and quick fixes for the problems it reads there. Only those of the [only] kinds (and their sub-kinds), where given.
     */
    suspend fun codeActions(file: FilePath, from: Place, to: Place = from, only: List<String>? = null): List<CodeAction> {
        if (!started()) return emptyList()
        val asked = buildJsonObject {
            put("textDocument", document(file))
            putJsonObject("range") { put("start", LanguageServer.position(from)); put("end", LanguageServer.position(to)) }
            putJsonObject("context") {
                putJsonArray("diagnostics") { }
                if (only != null) putJsonArray("only") { for (kind in only) add(kind) }
            }
        }
        completed()
        val answer = server!!.request("textDocument/codeAction", asked) as? JsonArray
        note("code actions ${file.name} $from: ${answer?.size ?: "none"}")
        if (answer == null) return emptyList()
        return decoded {
            answer.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                // A bare command (not an action with edits) is for the editor of the extension that runs it.
                if (o["command"] is JsonPrimitive) return@mapNotNull null
                val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                CodeAction(title, o["kind"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["isPreferred"]?.jsonPrimitive?.booleanOrNull == true, o)
            }
        }
    }

    /**
     * What [action] changes, by file: its edits in each file's text as it is now, worked out as it is chosen
     * (`codeAction/resolve`); null where it cannot be made (an action that renames or moves files, or only runs a command).
     */
    suspend fun edits(action: CodeAction): Map<FilePath, List<Edit>>? {
        if (!started()) return null
        val item = if (action.item["edit"] is JsonObject) action.item
        else server!!.request("codeAction/resolve", action.item, timeoutMillis = 10_000) as? JsonObject ?: return null
        val changes = changesOf(item["edit"] as? JsonObject ?: return null)
        if (changes.any { it !is Change.Text }) return null
        return changes.filterIsInstance<Change.Text>().groupBy({ it.file }, { it.edits }).mapValues { (_, lists) -> lists.flatten() }.takeIf { it.isNotEmpty() }
    }

    /**
     * [file]'s semantic tokens as it reads the text it was last told of (`textDocument/semanticTokens/full`), by line,
     * as `[start, end, class id]` triples of columns ([ditto.ide.code.SemanticTokenClasses], its kind's language); null
     * where it gave none.
     */
    suspend fun semanticTokens(file: FilePath): List<IntArray?>? {
        if (!started() || semanticTypes.isEmpty()) return null
        completed()
        val answer = server!!.request("textDocument/semanticTokens/full", buildJsonObject { put("textDocument", document(file)) }) as? JsonObject
        val data = answer?.get("data") as? JsonArray
        note("semantic tokens ${file.name} v${versions[file]}: ${data?.let { it.size / 5 } ?: "none"}")
        return data?.let { decoded { tokenLines(it) } }
    }

    // Semantic tokens as the protocol packs them, five numbers for each, by line as [semanticTokens] gives them.
    private fun tokenLines(packed: JsonArray): List<IntArray?> {
        val data = packed.map { (it as JsonPrimitive).int }
        val lines = ArrayList<ArrayList<Int>?>()
        var line = 0
        var start = 0
        var i = 0
        while (i + 4 < data.size) {
            val deltaLine = data[i]
            line += deltaLine
            start = if (deltaLine == 0) start + data[i + 1] else data[i + 1]
            val type = semanticTypes.getOrNull(data[i + 3])
            if (type != null) {
                val bits = data[i + 4]
                val modifiers = semanticModifiers.filterIndexed { bit, _ -> bits and (1 shl bit) != 0 }
                while (lines.size <= line) lines += null
                val on = lines[line] ?: ArrayList<Int>().also { lines[line] = it }
                on += start
                on += start + data[i + 2]
                on += ditto.ide.code.SemanticTokenClasses.of(kind.semanticLanguage, type, modifiers).id
            }
            i += 5
        }
        return lines.map { it?.toIntArray() }
    }

    /** What it offers to complete at [place], in its own order. */
    suspend fun completion(file: FilePath, place: Place): List<Completion> {
        if (!started()) return emptyList()
        completing.update { it + 1 }
        val given = try {
            server!!.request("textDocument/completion", at(file, place))
        } finally {
            completing.update { it - 1 }
        }
        val items = when (val answer = given ?: return emptyList()) {
            is JsonArray -> answer
            is JsonObject -> answer["items"]?.jsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return decoded { items.map { completionOf(it.jsonObject) }.sortedBy { it.sortText } }
    }

    /**
     * [offer] with the edits it brings elsewhere (an import of a name not yet imported), which the server works out only
     * when one is chosen (`completionItem/resolve`), as VS Code asks for them; [offer] itself where it has them already.
     */
    suspend fun resolve(offer: Completion): Completion {
        val item = offer.item ?: return offer
        if (offer.extraEdits.isNotEmpty() || item["data"] == null || !started()) return offer
        val answer = server!!.request("completionItem/resolve", item, timeoutMillis = 5_000) as? JsonObject ?: return offer
        return completionOf(answer)
    }

    private fun completionOf(item: JsonObject): Completion {
        val label = item["label"]!!.jsonPrimitive.content
        val edit = item["textEdit"] as? JsonObject
        val range = (edit?.get("range") ?: edit?.get("replace"))?.jsonObject
        val details = item["labelDetails"] as? JsonObject
        val detail = listOfNotNull(details?.get("detail")?.jsonPrimitive?.content, details?.get("description")?.jsonPrimitive?.content ?: item["detail"]?.jsonPrimitive?.content).joinToString(" ")
        val written = edit?.get("newText")?.jsonPrimitive?.content ?: item["insertText"]?.jsonPrimitive?.content ?: label
        val (insert, caret, caretEnd) = if ((item["insertTextFormat"] as? JsonPrimitive)?.int == 2) snippet(written) else Triple(written, written.length, written.length)
        return Completion(
            label = label, insert = insert,
            from = range?.get("start")?.let(LanguageServer::place), to = range?.get("end")?.let(LanguageServer::place),
            kind = (item["kind"] as? JsonPrimitive)?.int ?: 0, detail = detail.trim(),
            sortText = item["sortText"]?.jsonPrimitive?.content ?: label,
            caret = caret, caretEnd = caretEnd,
            extraEdits = (item["additionalTextEdits"] as? JsonArray).orEmpty().map { e ->
                val o = e.jsonObject
                val r = o["range"]!!.jsonObject
                Edit(LanguageServer.place(r["start"]!!), LanguageServer.place(r["end"]!!), o["newText"]!!.jsonPrimitive.content)
            },
            item = item,
        )
    }

    /**
     * [file]'s text formatted by the server (`textDocument/formatting`), with [indent] as its indent, as the edits that
     * make it; null where it gave none or failed.
     */
    suspend fun formatting(file: FilePath, indent: String): List<Edit>? {
        if (!started()) return null
        val asked = buildJsonObject {
            put("textDocument", document(file))
            putJsonObject("options") {
                put("tabSize", if (indent == "\t") 4 else indent.length)
                put("insertSpaces", indent != "\t")
            }
        }
        val answer = server!!.request("textDocument/formatting", asked) as? JsonArray ?: return null
        return answer.map { e ->
            val o = e.jsonObject
            val r = o["range"]!!.jsonObject
            Edit(LanguageServer.place(r["start"]!!), LanguageServer.place(r["end"]!!), o["newText"]!!.jsonPrimitive.content)
        }
    }

    override fun close() {
        val active = synchronized(followedLock) { followed.values.toList().also { followed.clear() } }
        for (entry in active) entry.listening.close()
        scope.cancel()
        server?.close()
    }

    /** Waits until a closed server's process has ended and released its handles. */
    suspend fun awaitExited() {
        server?.exited?.await()
    }

    companion object {
        /** How long after an edit its file's problems are asked for, so a burst of typing asks once. */
        const val ASK_PAUSE_MILLIS = 50L

        /** The kinds of code action the editor takes, as the protocol names them. */
        private val CODE_ACTION_KINDS = listOf("", "quickfix", "refactor", "refactor.extract", "refactor.inline", "refactor.rewrite", "source", "source.organizeImports")

        /** [file], under [from], as it lies under [to]; itself where it is not under [from]. */
        private fun moved(file: FilePath, from: FilePath, to: FilePath): FilePath = when {
            from == to || !file.startsWith(from) -> file
            file == from -> to
            else -> to.resolve(file.text.substring(from.text.length).trimStart('/'))
        }
    }

    /** [file] as the server is told of it. */
    protected fun uriOf(file: FilePath): String = fileUri(moved(file, root, realRoot))

    /** The file the server says by [uri]. */
    protected fun fileOf(uri: String): FilePath? = fileOfUri(uri)?.let { moved(it, realRoot, root) }
}
