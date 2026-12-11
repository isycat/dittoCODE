package ditto.ide.code.rust

import ditto.ide.code.LanguageServer
import ditto.ide.code.Place
import ditto.ide.code.TextChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Rust analysed as VS Code and RustRover analyse it: by rust-analyzer, the toolchain's own (found as rustfmt is,
 * [RustFormat.tool]), one server for each Cargo workspace, started in the workspace's directory as a terminal there
 * would start it, nothing configured. Its problems come as it publishes them (and from `cargo check` as a file is
 * saved, as VS Code's do); hover, go to definition and completion are asked of it as they are wanted.
 */
object RustAnalyzer {
    /** One problem rust-analyzer or `cargo check` reports in a file. */
    class Problem(val start: Place, val end: Place, val error: Boolean, val message: String, val source: String = "")

    /** A place in a file. */
    class Location(val file: Path, val place: Place)

    /** A stretch of a file's text, from [start] to [end]. */
    class Span(val file: Path, val start: Place, val end: Place)

    /** One part of a change rust-analyzer gives across the workspace (a rename's), done in its order. */
    sealed interface Change {
        /** [edits] to [file]'s text as it stands at this part, none overlapping, each in the text before any of them. */
        class Text(val file: Path, val edits: List<Edit>) : Change

        /** The file [from] renamed [to] (a module renamed with its file). */
        class Moved(val from: Path, val to: Path) : Change
    }

    /** What rust-analyzer gave for a change: its parts, or [why] it gave none. */
    class Changes(val parts: List<Change>, val why: String?)

    /**
     * One completion rust-analyzer offers: what shows, what it puts in, where the caret goes in it ([caret], the first
     * tab stop of its snippet, selected from [caret] to [caretEnd]), its kind (the protocol's number) and its detail.
     */
    class Completion(val label: String, val insert: String, val from: Place?, val to: Place?, val kind: Int, val detail: String, val sortText: String, val caret: Int = insert.length, val caretEnd: Int = caret, val extraEdits: List<Edit> = emptyList(), internal val item: JsonObject? = null)

    /**
     * One action rust-analyzer offers at a place (an assist or a quick fix): its [title], its [kind] (the protocol's, as
     * `quickfix` or `refactor.extract.function`), and whether it is [preferred]. Its edits are worked out as it is chosen ([Server.edits]).
     */
    class CodeAction(val title: String, val kind: String, val preferred: Boolean, internal val item: JsonObject) {
        /** Whether it fixes a problem, as the bulb shows. */
        val fix: Boolean get() = kind == "quickfix" || kind.startsWith("quickfix.")
    }

    /** A use of the name at the caret, from [start] to [end]: [write] where it is written (the protocol's kind 3), else read. */
    class Use(val start: Place, val end: Place, val write: Boolean)

    /** The count of uses above a declaration: [count] uses of the one that begins at [place], whose name is at [target]. */
    class Lens(val place: Place, val target: Place, val count: Int)

    /**
     * A hint drawn at [place]: a parameter's name before an argument, as `width:`, or a binding's type after its name, as
     * `: Vec<u8>` ([type]) (rust-analyzer's parameter and type inlay hints).
     */
    class Hint(val place: Place, val text: String, val type: Boolean = false)

    /**
     * An edit: [text] in place of [from] to [to]. An edit rust-analyzer gives as a snippet is [text] as it reads, and where the
     * caret goes in it ([stop], the first tab stop's offsets in [text], selected: the name a refactoring has made, to be renamed).
     * Also an edit elsewhere in the file that comes with a completion: the `use` line of an item not yet imported.
     */
    class Edit(val from: Place, val to: Place, val text: String, val stop: IntRange? = null)

    /**
     * A snippet (the protocol's syntax: `$1`, `${1:text}`, `${1|a,b|}`, `$0`) read as the text it puts in, with the
     * first tab stop ($1 before $2, $0 last) as the caret and its text selected. Escaped `\$`, `\}` and `\\` are kept.
     */
    fun snippet(text: String): Triple<String, Int, Int> {
        val out = StringBuilder()
        val stops = HashMap<Int, IntRange>()
        fun stop(n: Int, from: Int) { stops.putIfAbsent(n, from until out.length) }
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

    /**
     * What the editor asks of rust-analyzer, whatever the project: a function's completion puts its parentheses in with
     * the caret between them where it takes arguments (rust-analyzer decides), not a placeholder for each argument.
     */
    private val CLIENT_SETTINGS = buildJsonObject {
        putJsonObject("completion") { putJsonObject("callable") { put("snippets", "add_parentheses") } }
        // The lenses the editor shows are the counts of references above declarations, as Kotlin's usage counts; none to run or debug.
        putJsonObject("lens") {
            put("enable", true)
            putJsonObject("run") { put("enable", false) }
            putJsonObject("debug") { put("enable", false) }
            putJsonObject("implementations") { put("enable", false) }
            putJsonObject("references") {
                for (kind in listOf("adt", "trait", "method", "enumVariant")) putJsonObject(kind) { put("enable", true) }
            }
        }
        // Go to Symbol lists functions, fields and constants as well as types, as IntelliJ's does; the workspace's own.
        putJsonObject("workspace") {
            putJsonObject("symbol") { putJsonObject("search") { put("kind", "all_symbols"); put("scope", "workspace"); put("limit", 256) } }
        }
        // Names before arguments and types after bindings (not where a constructor names it) are all the editor shows, as
        // Kotlin's are: the others are not worked out.
        putJsonObject("inlayHints") {
            putJsonObject("parameterHints") { put("enable", true) }
            putJsonObject("typeHints") { put("enable", true); put("hideNamedConstructor", true); put("hideClosureInitialization", false) }
            putJsonObject("chainingHints") { put("enable", false) }
            putJsonObject("closingBraceHints") { put("enable", false) }
            putJsonObject("bindingModeHints") { put("enable", false) }
            putJsonObject("lifetimeElisionHints") { put("enable", "never") }
            putJsonObject("closureReturnTypeHints") { put("enable", "never") }
            putJsonObject("discriminantHints") { put("enable", "never") }
            putJsonObject("genericParameterHints") { putJsonObject("lifetime") { put("enable", false) }; putJsonObject("type") { put("enable", false) }; putJsonObject("const") { put("enable", false) } }
            putJsonObject("implicitDrops") { put("enable", false) }
            putJsonObject("expressionAdjustmentHints") { put("enable", "never") }
            putJsonObject("rangeExclusiveHints") { put("enable", false) }
        }
    }

    /** The kinds of code action the editor takes, as the protocol names them. */
    private val CODE_ACTION_KINDS = listOf("", "quickfix", "refactor", "refactor.extract", "refactor.inline", "refactor.rewrite", "source", "source.organizeImports")

    private val servers = ConcurrentHashMap<Path, Server>()

    init {
        // Each server is asked to exit with the IDE; one that does not ends as its input closes with the IDE's process.
        Runtime.getRuntime().addShutdownHook(Thread({ closeAll() }, "ditto-ide-rust-analyzer-exit"))
    }

    /** Why the server for [file]'s workspace could not run, where it could not; null while it runs or before it starts. */
    fun failure(file: Path): String? = workspaceOf(file)?.let { servers[it]?.failure }

    // Library sources (a crate's from Cargo's registry, the standard library's) opened from a server's answers, and that server.
    private val lent = ConcurrentHashMap<Path, Server>()

    /** The running server that analyses [file], started by [start]; null where none runs. */
    fun running(file: Path): Server? {
        val at = file.toAbsolutePath().normalize()
        lent[at]?.takeIf { it.alive }?.let { return it }
        if (isLibrary(at)) return null
        return workspaceOf(at)?.let { servers[it] }?.takeIf { it.alive }
    }

    /** The servers running for workspaces in [directory], or holding it. */
    fun runningIn(directory: Path): List<Server> {
        val at = directory.toAbsolutePath().normalize()
        return servers.entries.filter { (root, server) -> server.alive && (root.startsWith(at) || at.startsWith(root)) }.map { it.value }
    }

    /** Has [server] answer for [file], a library source it led to, as VS Code's rust-analyzer does: no server of its own. */
    fun lend(file: Path, server: Server) {
        val at = file.toAbsolutePath().normalize()
        if (isLibrary(at) || workspaceOf(at) == null) lent[at] = server
    }

    /**
     * The server analysing the Cargo workspace [file] is in, started as the first of its files opens; null outside a
     * Cargo package (rust-analyzer then reads the file alone, as VS Code's "detached file") and for a library source
     * no server led to. One that failed is started again only [RETRY_MILLIS] after it was started.
     */
    suspend fun start(file: Path): Server? = withContext(Dispatchers.IO) {
        val at = file.toAbsolutePath().normalize()
        lent[at]?.let { return@withContext it.takeIf { it.alive } }
        if (isLibrary(at)) return@withContext null
        val root = workspaceOf(at) ?: return@withContext null
        synchronized(servers) {
            val old = servers[root]
            if (old != null && (old.alive || System.currentTimeMillis() - old.startedAt < RETRY_MILLIS)) return@withContext old
            old?.close()
            Server(root).also { servers[root] = it }
        }
    }

    const val RETRY_MILLIS = 30_000L

    /** Variables the servers of a workspace root (and the Cargo runs they start) are given beside the IDE's own: none in the editor. */
    @Volatile
    var cargoEnvironment: (Path) -> Map<String, String> = { emptyMap() }

    /** How long after an edit its file's problems are asked for, so a burst of typing asks once. */
    const val ASK_PAUSE_MILLIS = 50L

    /**
     * The rust-analyzer for the workspace at [root]: the one dittoCODE ships (`ditto.ide.rustAnalyzer`), as VS Code's
     * extension runs the one it ships, whatever the toolchain; else, in a dittoCODE that ships none (run from its build),
     * the toolchain's own (rustup's component, as the project's rust-toolchain file picks it); null where there is
     * neither. Not the toolchain's first: rustup's lags rust-analyzer's own releases by months, and every one up to
     * 1.100.1 never publishes its own errors once the workspace's build scripts have run (fixed in its 2026-11-02 release),
     * so errors would come only from `cargo check` on save. Macros are expanded by the toolchain's own proc-macro server
     * either way, which rust-analyzer finds in the toolchain, so they match its compiler.
     */
    fun command(root: Path): String? {
        System.getProperty("ditto.ide.rustAnalyzer")?.takeIf { Files.isRegularFile(Path.of(it)) }?.let { return it }
        val toolchain = RustFormat.tool("rust-analyzer")
        val runs = runCatching {
            val process = ProcessBuilder(toolchain, "--version").directory(root.toFile()).redirectErrorStream(true)
                .apply { environment()["RUSTUP_AUTO_INSTALL"] = "0" }.start()
            process.inputStream.readAllBytes()
            process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0
        }.getOrDefault(false)
        return toolchain.takeIf { runs }
    }

    // Where Cargo keeps the crates it fetched and where rustup keeps the toolchains, with the standard library's sources.
    private val libraryRoots: List<Path> by lazy {
        val home = Path.of(System.getProperty("user.home"))
        val cargo = System.getenv("CARGO_HOME")?.let(Path::of) ?: home.resolve(".cargo")
        val rustup = System.getenv("RUSTUP_HOME")?.let(Path::of) ?: home.resolve(".rustup")
        listOf(cargo.resolve("registry"), cargo.resolve("git"), rustup.resolve("toolchains")).map { it.toAbsolutePath().normalize() }
    }

    private fun isLibrary(file: Path) = libraryRoots.any { file.startsWith(it) }

    private val workspaces = ConcurrentHashMap<Path, Path>()

    /**
     * The directory of the workspace [file]'s package belongs to: as `cargo locate-project --workspace` finds it from
     * the file's directory, cached for each package's manifest.
     */
    fun workspaceOf(file: Path): Path? {
        val manifest = generateSequence(file.toAbsolutePath().parent) { it.parent }.map { it.resolve("Cargo.toml") }.firstOrNull { Files.isRegularFile(it) } ?: return null
        return workspaces[manifest] ?: runCatching {
            val process = ProcessBuilder(RustFormat.tool("cargo"), "locate-project", "--workspace", "--message-format", "plain")
                .directory(manifest.parent.toFile()).redirectErrorStream(false).apply { environment()["RUSTUP_AUTO_INSTALL"] = "0" }.start()
            val out = process.inputStream.readAllBytes().decodeToString().trim()
            process.errorStream.readAllBytes()
            if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0 || out.isEmpty()) manifest.parent else Path.of(out).parent
        }.getOrDefault(manifest.parent).toAbsolutePath().normalize().also { workspaces[manifest] = it }
    }

    fun uriOf(file: Path): String = file.toAbsolutePath().normalize().toUri().toString()

    fun fileOf(uri: String): Path? = runCatching { Path.of(URI(uri)).toAbsolutePath().normalize() }.getOrNull()

    /** One rust-analyzer, for the workspace at [root]. */
    class Server internal constructor(val root: Path) : AutoCloseable {
        private val diagnostics = ConcurrentHashMap<Path, MutableStateFlow<List<Problem>>>()
        private val versions = ConcurrentHashMap<Path, Int>()
        private val savedLoading: MutableSet<Path> = ConcurrentHashMap.newKeySet()

        // Its own problems (its reading of the text), asked of it for each open file (LSP 3.17's textDocument/diagnostic,
        // as VS Code's client asks), and those it publishes, which are `cargo check`'s: a file shows both.
        private val own = ConcurrentHashMap<Path, List<Problem>>()
        private val checked = ConcurrentHashMap<Path, List<Problem>>()

        // The ask under way for each file, replaced by the next as the text changes.
        private val asking = ConcurrentHashMap<Path, Job>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        // The version of each open file whose text is what is on disk: as opened, and as last saved.
        private val diskVersions = ConcurrentHashMap<Path, Int>()

        // Its own errors the compiler refuted (it compiled their code clean as it is), moved with each edit; one whose code
        // is edited is taken away, and shows again as it is read anew. Each file's list is guarded by itself.
        private val refuted = ConcurrentHashMap<Path, MutableList<Problem>>()

        // Which files the compiler compiled clean, read as the first problems come and after each check.
        private val compiled = CompilerChecked(root)

        @Volatile
        private var compiledRead = false

        // What passed between it and the editor lately, each with its time from the start: said where a test of it fails.
        private val notes = java.util.ArrayDeque<String>()

        private fun note(what: String) = synchronized(notes) {
            notes.addLast("${System.currentTimeMillis() - startedAt} ms $what")
            if (notes.size > 64) notes.removeFirst()
        }

        /** The last of what passed between it and the editor (starts, statuses, problems, saves), oldest first. */
        fun notes(): String = synchronized(notes) { notes.joinToString("\n") }

        /** When it was started, in milliseconds since the epoch. */
        val startedAt = System.currentTimeMillis()

        /** Why it could not start or stopped, where it did. */
        @Volatile
        var failure: String? = null
            private set

        private val server: LanguageServer? = try {
            val command = command(root)
            if (command == null) {
                failure = "rust-analyzer is not installed: the project's toolchain has none (rustup component add rust-analyzer) and this dittoCODE ships none"
                null
            } else {
                val process = ProcessBuilder(command).directory(root.toFile()).apply { environment()["RUSTUP_AUTO_INSTALL"] = "0"; environment() += cargoEnvironment(root) }.start()
                LanguageServer(process, "rust-analyzer", ::notified, ::asked)
            }
        } catch (failure: java.io.IOException) {
            this.failure = "rust-analyzer could not be started (${failure.message})"
            null
        }

        private val ready = kotlinx.coroutines.CompletableDeferred<Boolean>()

        /**
         * Whether rust-analyzer has read the workspace and has nothing left to load (its `experimental/serverStatus`,
         * as VS Code's status item shows it). Until then hover, definition and completion can answer nothing.
         */
        val loaded = MutableStateFlow(false)

        /**
         * Why the workspace's build cannot run, as a terminal in it says it ([BuildCause]); null where it runs. Asked of Cargo
         * once rust-analyzer, loaded, reports its health other than ok, and again as that report changes.
         */
        val cause = MutableStateFlow<String?>(null)

        // The health it last reported once loaded, the asking of Cargo for the cause it reports, and the cause last told.
        private var health: String? = null
        private var causing: Job? = null
        private val told = java.util.concurrent.atomic.AtomicReference<String?>()

        /** Whether [found] is a cause not yet told, for the one telling it: each new cause is told once, however many files show it. */
        fun tell(found: String): Boolean = told.getAndSet(found) != found

        /** How many of its `cargo check` runs have ended (each save starts one), as its progress reports them. */
        val checks = MutableStateFlow(0)

        /** When it last published problems, in milliseconds since the epoch; 0 before any. */
        @Volatile
        var lastPublished = 0L
            private set

        val alive: Boolean get() = server != null && server.stopped == null

        /** Waits until it has stopped (at once where it never ran), and says why. */
        suspend fun ended(): String = server?.ended?.await()?.let { why -> failure ?: "rust-analyzer stopped: $why".also { failure = it } } ?: failure ?: "rust-analyzer did not start"

        init {
            if (server != null) Thread({ initialize(server) }, "ditto-ide-rust-analyzer-start").apply { isDaemon = true; start() }
            else ready.complete(false)
        }

        private fun initialize(server: LanguageServer) {
            val answer = kotlinx.coroutines.runBlocking {
                server.request("initialize", buildJsonObject {
                    put("processId", ProcessHandle.current().pid())
                    put("rootUri", uriOf(root))
                    putJsonArray("workspaceFolders") { addJsonObject { put("uri", uriOf(root)); put("name", root.fileName?.toString() ?: "workspace") } }
                    putJsonObject("clientInfo") { put("name", "dittoCODE") }
                    put("initializationOptions", CLIENT_SETTINGS)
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
                                putJsonArray("tokenTypes") { for (type in SEMANTIC_TYPES) add(type) }
                                putJsonArray("tokenModifiers") { for (modifier in SEMANTIC_MODIFIERS) add(modifier) }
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
                            putJsonObject("inlayHint") { put("dynamicRegistration", false) }
                            putJsonObject("codeLens") { put("dynamicRegistration", false) }
                            putJsonObject("publishDiagnostics") { put("relatedInformation", false); put("versionSupport", true) }
                            // Its own problems are asked for, as VS Code's client asks: then a file opened before the
                            // workspace loaded gets them once it has, at its refresh, which a published file never did.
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
                        putJsonObject("experimental") {
                            put("serverStatusNotification", true)
                            // Edits that name where the caret goes (the name an extracted function is given) say so, as VS Code takes them.
                            put("snippetTextEdit", true)
                            // The lenses' counts are the locations of its showReferences command, which it gives only to a client that runs one.
                            putJsonObject("commands") { putJsonArray("commands") { add("rust-analyzer.showReferences") } }
                        }
                    }
                }, timeoutMillis = 60_000)
            }
            if (answer == null) {
                failure = "rust-analyzer did not start${server.stopped?.let { ": $it" } ?: ""}"
                ready.complete(false)
                return
            }
            (answer as? JsonObject)?.get("capabilities")?.let { it as? JsonObject }?.get("semanticTokensProvider")?.let { it as? JsonObject }?.get("legend")?.let { it as? JsonObject }?.let { legend ->
                semanticTypes = (legend["tokenTypes"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
                semanticModifiers = (legend["tokenModifiers"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
            }
            server.notify("initialized", buildJsonObject { })
            ready.complete(true)
        }

        /** Waits until it has started; false where it could not. */
        suspend fun started(): Boolean = ready.await() && alive

        private fun notified(method: String, params: JsonElement?) {
            if (method == "experimental/serverStatus") {
                val quiescent = (params as? JsonObject)?.get("quiescent")?.jsonPrimitive?.booleanOrNull == true
                loaded.value = quiescent
                note("status ${(params as? JsonObject)?.get("quiescent")}")
                if (quiescent) reported((params as JsonObject)["health"]?.jsonPrimitive?.content ?: "ok", params["message"]?.jsonPrimitive?.contentOrNull)
                // A save while it loads runs no `cargo check`: the load starts its checks afresh. Saved again once loaded.
                if (quiescent) for (file in savedLoading.toList()) { savedLoading.remove(file); saved(file) }
                return
            }
            // A check (`cargo check`, rust-analyzer's "flycheck") ended: what the compiler compiled clean is read again,
            // and every open file shown again by it.
            if (method == "\$/progress") {
                val o = params as? JsonObject ?: return
                val token = (o["token"] as? JsonPrimitive)?.content ?: return
                if ("flycheck" in token && (o["value"] as? JsonObject)?.get("kind")?.jsonPrimitive?.content == "end") {
                    compiled.read()
                    compiledRead = true
                    note("check ended")
                    checks.value += 1
                    for (file in versions.keys) show(file)
                }
                return
            }
            if (method != "textDocument/publishDiagnostics" || params == null) return
            val o = params.jsonObject
            val file = fileOf(o["uri"]!!.jsonPrimitive.content) ?: return
            // Published for text since changed: its places are of the old text, and newer ones follow.
            val version = (o["version"] as? JsonPrimitive)?.intOrNull
            if (version != null && version < (versions[file] ?: version)) { note("problems ${file.fileName} v$version dropped: text is v${versions[file]}"); return }
            val sources = o["diagnostics"]!!.jsonArray.mapNotNull { (it.jsonObject["source"] as? JsonPrimitive)?.content }.distinct()
            val found = problemsOf(o["diagnostics"]!!.jsonArray)
            note("problems ${file.fileName} v$version: ${found.count { it.error }} errors, ${found.size - found.count { it.error }} others${if (sources.isEmpty()) "" else " from " + sources.joinToString()}")
            checked[file] = found
            show(file)
        }

        // Its health once loaded: other than ok, Cargo is asked why the build cannot run (rust-analyzer's message does not say).
        @Synchronized
        private fun reported(health: String, message: String?) {
            val now = "$health $message"
            if (now == this.health) return
            this.health = now
            causing?.cancel()
            if (health == "ok") {
                causing = null
                cause.value = null
                told.set(null)
                return
            }
            causing = scope.launch {
                val found = kotlinx.coroutines.runInterruptible { BuildCause.of(root) }
                note("cause: $found")
                cause.value = found
                if (found == null) told.set(null)
            }
        }

        private fun problemsOf(items: JsonArray): List<Problem> = items.map { d ->
            val diagnostic = d.jsonObject
            val range = diagnostic["range"]!!.jsonObject
            val severity = (diagnostic["severity"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 1
            Problem(LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!), severity == 1, diagnostic["message"]!!.jsonPrimitive.content, (diagnostic["source"] as? JsonPrimitive)?.content.orEmpty())
        }

        /**
         * Shows [file]'s problems: `cargo check`'s always, and rust-analyzer's own reading of its text, less three kinds of
         * its errors:
         * - one where the compiler reports an error over the same code (said by both: the compiler's words are kept);
         * - one the compiler refuted: it compiled the file clean as it is on disk ([CompilerChecked.clean]) and the
         *   editor's text is that. A crate with any error is never clean, so no error of a crate that does not compile is
         *   refuted. A refuted error stays refuted while its code is unedited; edited, it shows until a check reads it;
         * - one in a file the compiler never read for this machine's target ([CompilerChecked.reached]: code for another
         *   system whose crate cannot be built here, a check stopped at a build script before it), which nothing here
         *   can confirm.
         */
        private fun show(file: Path) {
            val compiler = checked[file].orEmpty()
            val reading = own[file].orEmpty().filter { mine -> !mine.error || compiler.none { it.error && it.start <= mine.end && mine.start <= it.end } }
            val errors = reading.filter { it.error }
            if (errors.isNotEmpty() && !compiledRead) { compiled.read(); compiledRead = true }
            if (errors.isNotEmpty() && versions[file]?.let { it == diskVersions[file] } == true && compiled.clean(file)) {
                val list = refuted.getOrPut(file) { ArrayList() }
                synchronized(list) { for (e in errors) if (list.none { it.same(e) }) list += e }
            }
            val gone = refuted[file]?.let { list -> synchronized(list) { list.toList() } }.orEmpty()
            // A file the compiler never read for this machine's target (code for another system whose crate cannot be
            // built here, a check stopped at a build script before it): its reading can be neither confirmed nor refuted.
            val unconfirmable = errors.isNotEmpty() && !compiled.reached(file)
            val shown = reading.filter { mine -> !mine.error || (!unconfirmable && gone.none { it.same(mine) }) }
            if (shown.size != reading.size) note("problems ${file.fileName}: ${reading.size - shown.size} of rust-analyzer's errors ${if (unconfirmable) "unconfirmable: the compiler never read it" else "refuted by the compiler"}")
            lastPublished = System.currentTimeMillis()
            flowOf(file).value = shown + compiler
        }

        private fun Problem.same(other: Problem) = start == other.start && end == other.end && message == other.message

        /**
         * Asks for open [file]'s own problems, for its text as it is now, [after] a pause in which a further edit asks again
         * instead. An answer for a text since changed is dropped: the ask the change made answers for the new text.
         */
        private fun ask(file: Path, after: Long = 0) {
            val server = server ?: return
            asking.put(file, scope.launch {
                if (after > 0) delay(after)
                if (!started()) return@launch
                val version = versions[file] ?: return@launch
                val answer = server.request("textDocument/diagnostic", buildJsonObject { put("textDocument", document(file)) }) as? JsonObject ?: return@launch
                if (versions[file] != version) return@launch
                val items = (answer["items"] as? JsonArray) ?: return@launch
                val found = problemsOf(items)
                note("asked ${file.fileName} v$version: ${found.count { it.error }} errors, ${found.size - found.count { it.error }} others")
                own[file] = found
                show(file)
            })?.cancel()
        }

        /** Counts the times it said its hints changed (the workspace loaded, a build script ran): they are asked for again. */
        val hintsRefreshed = MutableStateFlow(0)

        /** Counts the times it said its lenses changed: the counts are asked for again. */
        val lensesRefreshed = MutableStateFlow(0)

        private fun asked(method: String, params: JsonElement?): JsonElement? = when (method) {
            "workspace/inlayHint/refresh" -> { hintsRefreshed.value += 1; JsonNull }
            "workspace/codeLens/refresh" -> { lensesRefreshed.value += 1; JsonNull }
            // rust-analyzer's own section gets what the editor itself needs; every other setting stays as rust-analyzer has it.
            // Its reading changed (the workspace loaded, a build script ran): every open file asked again.
            "workspace/diagnostic/refresh" -> { for (file in versions.keys) ask(file); JsonNull }
            // Its reading changed: the open files' semantic tokens are asked for again.
            "workspace/semanticTokens/refresh" -> { semanticRefreshes.value++; JsonNull }
            "workspace/configuration" -> buildJsonArray {
                params?.jsonObject?.get("items")?.jsonArray?.forEach { item ->
                    add(if ((item as? JsonObject)?.get("section")?.jsonPrimitive?.content == "rust-analyzer") CLIENT_SETTINGS else JsonNull)
                }
            }
            else -> null
        }

        private fun flowOf(file: Path) = diagnostics.getOrPut(file.toAbsolutePath().normalize()) { MutableStateFlow(emptyList()) }

        /** The problems last published for [file]. */
        fun problems(file: Path): StateFlow<List<Problem>> = flowOf(file)

        private fun document(file: Path) = buildJsonObject { put("uri", uriOf(file)) }

        /** Tells it [file] is open with [text]; once [started], before any of its changes. */
        fun opened(file: Path, text: String) {
            if (!alive) return
            versions[file] = 1
            diskVersions[file] = 1
            note("opened ${file.fileName}")
            server!!.notify("textDocument/didOpen", buildJsonObject {
                putJsonObject("textDocument") { put("uri", uriOf(file)); put("languageId", "rust"); put("version", 1); put("text", text) }
            })
            ask(file)
        }

        /** Tells it of [change] to open [file], in the text's lines and columns before it, as an incremental change. */
        fun changed(file: Path, change: TextChange) {
            val server = server ?: return
            val version = versions.computeIfPresent(file) { _, v -> v + 1 } ?: return
            note("changed ${file.fileName} v$version")
            // Refuted errors move with the edit; one whose code it touched goes, and shows again as rust-analyzer reads it anew.
            refuted[file]?.let { list ->
                synchronized(list) {
                    list.removeAll { it.end >= change.start && it.start <= change.oldEnd }
                    list.replaceAll { Problem(change.map(it.start), change.map(it.end), it.error, it.message) }
                }
            }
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

        /** Tells it [file] was saved, which runs `cargo check` over the workspace, as VS Code's rust-analyzer does. */
        fun saved(file: Path) {
            if (!versions.containsKey(file)) return
            versions[file]?.let { diskVersions[file] = it }
            if (!loaded.value) savedLoading.add(file)
            note("saved ${file.fileName}${if (loaded.value) "" else " while it loads"}")
            server?.notify("textDocument/didSave", buildJsonObject { put("textDocument", document(file)) })
        }

        fun closed(file: Path) {
            if (versions.remove(file) == null) return
            asking.remove(file)?.cancel()
            own.remove(file)
            diskVersions.remove(file)
            refuted.remove(file)
            note("closed ${file.fileName}")
            server?.notify("textDocument/didClose", buildJsonObject { put("textDocument", document(file)) })
        }

        private fun at(file: Path, place: Place) = buildJsonObject {
            put("textDocument", document(file))
            put("position", LanguageServer.position(place))
        }

        /** What it says of the name at [place]: its signature and documentation, as plain text; null where it says nothing. */
        suspend fun hover(file: Path, place: Place): String? {
            if (!started()) return null
            val answer = server!!.request("textDocument/hover", at(file, place)) as? JsonObject ?: return null
            val contents = answer["contents"] ?: return null
            val text = when (contents) {
                is JsonObject -> contents["value"]?.jsonPrimitive?.content
                is JsonArray -> contents.joinToString("\n\n") { (it as? JsonObject)?.get("value")?.jsonPrimitive?.content ?: it.jsonPrimitive.content }
                is JsonPrimitive -> contents.content
            } ?: return null
            return plainText(text).takeIf { it.isNotBlank() }
        }

        /** Where the name at [place] is declared; null where it knows of no declaration. */
        suspend fun definition(file: Path, place: Place): Location? {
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

        /** Where the name at [place] is used across the workspace, with its declaration where [declaration]; empty where it finds none. */
        suspend fun references(file: Path, place: Place, declaration: Boolean = false): List<Span> {
            if (!started()) return emptyList()
            val asked = buildJsonObject {
                put("textDocument", document(file))
                put("position", LanguageServer.position(place))
                putJsonObject("context") { put("includeDeclaration", declaration) }
            }
            val answer = server!!.request("textDocument/references", asked) as? JsonArray ?: return emptyList()
            return answer.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                val range = o["range"]?.jsonObject ?: return@mapNotNull null
                Span(fileOf(o["uri"]?.jsonPrimitive?.content ?: return@mapNotNull null) ?: return@mapNotNull null, LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!))
            }
        }

        /**
         * What the call round [place] can be given (`textDocument/signatureHelp`), as Parameter Info shows it: each
         * signature's parameters alone (`x: i32, y: i32`), as IntelliJ shows a call's, the one at the caret marked; null
         * where the place is in no call.
         */
        suspend fun parameterInfo(file: Path, place: Place): ditto.ide.ParameterInfo? {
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
         * Implementations lists them: a trait's impls, a trait method's implementations, a type's impls; each by its name.
         */
        suspend fun implementations(file: Path, place: Place): List<Span> {
            if (!started()) return emptyList()
            val answer = server!!.request("textDocument/implementation", at(file, place))
            val items = when (answer) {
                is JsonArray -> answer
                is JsonObject -> JsonArray(listOf(answer))
                else -> return emptyList()
            }
            return items.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                val range = o["range"]?.jsonObject ?: return@mapNotNull null
                Span(fileOf(o["uri"]?.jsonPrimitive?.content ?: return@mapNotNull null) ?: return@mapNotNull null, LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!))
            }
        }

        /** The recursive expansion of the macro call round [place] (`rust-analyzer/expandMacro`): its name and code; null where it is in none. */
        suspend fun expandMacro(file: Path, place: Place): Pair<String, String>? {
            if (!started()) return null
            val answer = server!!.request("rust-analyzer/expandMacro", at(file, place)) as? JsonObject ?: return null
            // Its name as rust-analyzer gives it, `square!`, without the `!`.
            val name = answer["name"]?.jsonPrimitive?.contentOrNull?.removeSuffix("!") ?: return null
            return name to (answer["expansion"]?.jsonPrimitive?.contentOrNull ?: return null)
        }

        /** A declaration of a file as `textDocument/documentSymbol` gives it, the declarations in it as its [children]. */
        class Outline(val name: String, val detail: String?, val kind: Int, val at: Place, val start: Place, val end: Place, val children: List<Outline>)

        /** [file]'s declarations as a tree (`textDocument/documentSymbol`), as VS Code's outline shows them. */
        suspend fun outline(file: Path): List<Outline> {
            if (!started()) return emptyList()
            val answer = server!!.request("textDocument/documentSymbol", buildJsonObject { putJsonObject("textDocument") { put("uri", uriOf(file)) } }) as? JsonArray ?: return emptyList()
            fun of(item: JsonElement): Outline? {
                val o = item as? JsonObject ?: return null
                val range = o["range"] as? JsonObject ?: return null
                val selection = o["selectionRange"] as? JsonObject ?: range
                return Outline(
                    o["name"]?.jsonPrimitive?.content ?: return null, (o["detail"] as? JsonPrimitive)?.contentOrNull, o["kind"]?.jsonPrimitive?.intOrNull ?: 0,
                    LanguageServer.place(selection["start"]!!), LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!),
                    (o["children"] as? JsonArray)?.mapNotNull(::of).orEmpty(),
                )
            }
            return answer.mapNotNull(::of)
        }

        /** A declaration `workspace/symbol` found: its name, its kind (the protocol's SymbolKind), what holds it and where its name is. */
        class Symbol(val name: String, val kind: Int, val container: String?, val file: Path, val place: Place)

        /** The workspace's declarations whose names match [query], as rust-analyzer's fuzzy search finds them (`workspace/symbol`). */
        suspend fun symbols(query: String): List<Symbol> {
            if (!started()) return emptyList()
            val answer = server!!.request("workspace/symbol", buildJsonObject { put("query", query) }) as? JsonArray ?: return emptyList()
            return answer.mapNotNull { item ->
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

        /** Why the name at [place] cannot be renamed, as rust-analyzer says it (`textDocument/prepareRename`); null where it can. */
        suspend fun cannotRename(file: Path, place: Place): String? {
            if (!started()) return failure ?: "rust-analyzer is not running"
            val answer = server!!.ask("textDocument/prepareRename", at(file, place)) ?: return "rust-analyzer gave no answer"
            return answer.error ?: if (answer.result == null || answer.result is JsonNull) "it names nothing rust-analyzer can rename" else null
        }

        /** The edits renaming what the name at [place] stands for to [newName] across the workspace, its files renamed with it (`textDocument/rename`). */
        suspend fun rename(file: Path, place: Place, newName: String): Changes {
            if (!started()) return Changes(emptyList(), failure ?: "rust-analyzer is not running")
            val asked = buildJsonObject {
                put("textDocument", document(file))
                put("position", LanguageServer.position(place))
                put("newName", newName)
            }
            val answer = server!!.ask("textDocument/rename", asked, timeoutMillis = 60_000) ?: return Changes(emptyList(), "rust-analyzer gave no answer")
            answer.error?.let { return Changes(emptyList(), it) }
            val edit = answer.result as? JsonObject ?: return Changes(emptyList(), "rust-analyzer found nothing to rename")
            return Changes(changesOf(edit), null)
        }

        // A text edit as rust-analyzer gives it: plain, or (insertTextFormat 2) a snippet, read as the text it puts in and its first tab stop.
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
        suspend fun uses(file: Path, place: Place): List<Use>? {
            if (!started()) return null
            val answer = server!!.request("textDocument/documentHighlight", at(file, place)) as? JsonArray
            note("uses ${file.fileName} $place: ${answer?.size ?: "none"}")
            if (answer == null) return null
            return answer.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                val range = o["range"]?.jsonObject ?: return@mapNotNull null
                Use(LanguageServer.place(range["start"]!!), LanguageServer.place(range["end"]!!), (o["kind"] as? JsonPrimitive)?.intOrNull == 3)
            }
        }

        /**
         * How many times each declaration in [file] is used, as its reference lenses count them (`textDocument/codeLens`, each
         * resolved by `codeLens/resolve`): one for each declaration it counts, in order; null where it gave no answer.
         */
        suspend fun lenses(file: Path): List<Lens>? {
            if (!started()) return null
            val server = server!!
            val answer = server.request("textDocument/codeLens", buildJsonObject { put("textDocument", document(file)) }) as? JsonArray ?: return null
            return kotlinx.coroutines.coroutineScope {
                answer.map { item ->
                    async {
                        val lens = item as? JsonObject ?: return@async null
                        val resolved = if (lens["command"] is JsonObject) lens else server.request("codeLens/resolve", lens, timeoutMillis = 20_000) as? JsonObject ?: return@async null
                        val command = resolved["command"] as? JsonObject ?: return@async null
                        if (command["command"]?.jsonPrimitive?.contentOrNull != "rust-analyzer.showReferences") return@async null
                        // Its arguments: the file, the declaration's name, and the places of its uses.
                        val arguments = command["arguments"] as? JsonArray ?: return@async null
                        val uses = (arguments.getOrNull(2) as? JsonArray)?.size ?: return@async null
                        val name = (arguments.getOrNull(1) as? JsonObject)?.let(LanguageServer::place) ?: return@async null
                        Lens(LanguageServer.place(resolved["range"]!!.jsonObject["start"]!!), name, uses)
                    }
                }.awaitAll().filterNotNull()
            }
        }

        /**
         * The names it shows before the arguments and the types after the bindings in [file] from [from] to [to]
         * (`textDocument/inlayHint`, those of the parameter and type kinds), in order; null where it gave no answer. The
         * label is as it draws it: a name ended by a colon (`width:`), a type begun by one (`: u32`).
         */
        suspend fun hints(file: Path, from: Place, to: Place): List<Hint>? {
            if (!started()) return null
            val asked = buildJsonObject {
                put("textDocument", document(file))
                putJsonObject("range") { put("start", LanguageServer.position(from)); put("end", LanguageServer.position(to)) }
            }
            val answer = server!!.request("textDocument/inlayHint", asked) as? JsonArray ?: return null
            return answer.mapNotNull { item ->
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

        /**
         * The actions it offers for the text from [from] to [to] of [file] (the caret where they are equal), in its own order:
         * assists, and quick fixes for the problems it reads there. Only those of the [only] kinds (and their sub-kinds), where given.
         */
        suspend fun codeActions(file: Path, from: Place, to: Place = from, only: List<String>? = null): List<CodeAction> {
            if (!started()) return emptyList()
            val asked = buildJsonObject {
                put("textDocument", document(file))
                putJsonObject("range") { put("start", LanguageServer.position(from)); put("end", LanguageServer.position(to)) }
                putJsonObject("context") {
                    putJsonArray("diagnostics") { }
                    if (only != null) putJsonArray("only") { for (kind in only) add(kind) }
                }
            }
            val answer = server!!.request("textDocument/codeAction", asked) as? JsonArray
            note("code actions ${file.fileName} $from: ${answer?.size ?: "none"}")
            if (answer == null) return emptyList()
            return answer.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                // A bare command (not an action with edits) is for the editor of the extension that runs it.
                if (o["command"] is JsonPrimitive) return@mapNotNull null
                val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                CodeAction(title, o["kind"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["isPreferred"]?.jsonPrimitive?.booleanOrNull == true, o)
            }
        }

        /**
         * What [action] changes, by file: its edits in each file's text as it is now, worked out as it is chosen
         * (`codeAction/resolve`); null where it cannot be made (an action that renames or moves files, or only runs a command).
         */
        suspend fun edits(action: CodeAction): Map<Path, List<Edit>>? {
            if (!started()) return null
            val item = if (action.item["edit"] is JsonObject) action.item
            else server!!.request("codeAction/resolve", action.item, timeoutMillis = 10_000) as? JsonObject ?: return null
            val changes = changesOf(item["edit"] as? JsonObject ?: return null)
            if (changes.any { it !is Change.Text }) return null
            return changes.filterIsInstance<Change.Text>().groupBy({ it.file }, { it.edits }).mapValues { (_, lists) -> lists.flatten() }.takeIf { it.isNotEmpty() }
        }

        // The semantic token types and modifiers its tokens are numbered by (its legend), as it answered initialize.
        @Volatile private var semanticTypes: List<String> = emptyList()
        @Volatile private var semanticModifiers: List<String> = emptyList()

        /** Counts the times it said its semantic tokens changed for reasons other than an edit (the workspace loaded). */
        val semanticRefreshes = MutableStateFlow(0)

        /**
         * [file]'s semantic tokens as it reads the text it was last told of (`textDocument/semanticTokens/full`), by line,
         * as `[start, end, class id]` triples of columns ([ditto.ide.code.SemanticTokenClasses], language `rust`); null
         * where it gave none.
         */
        suspend fun semanticTokens(file: Path): List<IntArray?>? {
            if (!started() || semanticTypes.isEmpty()) return null
            val answer = server!!.request("textDocument/semanticTokens/full", buildJsonObject { put("textDocument", document(file)) }) as? JsonObject
            val data = (answer?.get("data") as? JsonArray)?.map { (it as JsonPrimitive).int }
            note("semantic tokens ${file.fileName} v${versions[file]}: ${data?.let { it.size / 5 } ?: "none"}")
            if (data == null) return null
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
                    on += ditto.ide.code.SemanticTokenClasses.of("rust", type, modifiers).id
                }
                i += 5
            }
            return lines.map { it?.toIntArray() }
        }

        /** What it offers to complete at [place], in its own order. */
        suspend fun completion(file: Path, place: Place): List<Completion> {
            if (!started()) return emptyList()
            val answer = server!!.request("textDocument/completion", at(file, place)) ?: return emptyList()
            val items = when (answer) {
                is JsonArray -> answer
                is JsonObject -> answer["items"]?.jsonArray ?: return emptyList()
                else -> return emptyList()
            }
            return items.map { completionOf(it.jsonObject) }.sortedBy { it.sortText }
        }

        /**
         * [offer] with the edits it brings elsewhere (an item's `use` line), which rust-analyzer works out only when one
         * is chosen (`completionItem/resolve`), as VS Code asks for them; [offer] itself where it has them already.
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

        override fun close() {
            scope.cancel()
            server?.close()
        }
    }

    // The semantic token types and modifiers the client knows, as VS Code with rust-analyzer's extension knows them:
    // the protocol's, then those the extension adds (its package.json's semanticTokenTypes and semanticTokenModifiers).
    private val SEMANTIC_TYPES = listOf(
        "namespace", "type", "class", "enum", "interface", "struct", "typeParameter", "parameter", "variable", "property",
        "enumMember", "event", "function", "method", "macro", "keyword", "modifier", "comment", "string", "number", "regexp",
        "operator", "decorator", "label",
        "angle", "arithmetic", "attribute", "attributeBracket", "bitwise", "boolean", "brace", "bracket", "builtinAttribute",
        "builtinType", "character", "colon", "comma", "comparison", "constParameter", "const", "derive", "deriveHelper", "dot",
        "escapeSequence", "formatSpecifier", "invalidEscapeSequence", "lifetime", "logical", "macroBang", "parenthesis",
        "procMacro", "punctuation", "selfKeyword", "selfTypeKeyword", "semicolon", "static", "toolModule", "typeAlias", "union",
        "unresolvedReference",
    )
    private val SEMANTIC_MODIFIERS = listOf(
        "declaration", "definition", "readonly", "static", "deprecated", "abstract", "async", "modification", "documentation",
        "defaultLibrary",
        "attribute", "callable", "constant", "consuming", "controlFlow", "crateRoot", "injected", "intraDocLink", "library",
        "macro", "mutable", "procMacro", "public", "reference", "trait", "unsafe",
    )

    /** Markdown as rust-analyzer's hover writes it, read as plain text: code fences and rules dropped, the text kept. */
    fun plainText(markdown: String): String = markdown.lines()
        .filterNot { it.trim().startsWith("```") || it.trim() == "---" }
        .joinToString("\n")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

    /** Stops every server, as the IDE closes. */
    fun closeAll() {
        for (server in servers.values) server.close()
        servers.clear()
    }
}
