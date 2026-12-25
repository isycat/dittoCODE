package ditto.ide.code.rust

import ditto.ide.tell
import com.isycat.compose.ditto.Tone
import ditto.ide.code.LanguageServer
import ditto.ide.lsp.LanguageServerClient
import ditto.ide.lsp.Lens
import ditto.ide.lsp.Problem
import ditto.ide.lsp.ServerKind
import ditto.ide.lsp.ServerAccess
import ditto.ide.code.Place
import ditto.ide.code.TextChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import ditto.ide.Disk
import ditto.ide.code.LockedMap
import ditto.ide.code.Programs
import ditto.ide.code.fileOfUri
import ditto.ide.code.fileUri
import ditto.ide.code.onProgramEnd
import ditto.ide.code.ownProcessId
import ditto.ide.interruptible
import ditto.ide.schema.wallClockMillis
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import toolkit.files.FilePath
import toolkit.shell.ChildProcess

/**
 * Rust analysed as VS Code and RustRover analyse it: by rust-analyzer, the toolchain's own (found as rustfmt is,
 * [Programs.tool]), one server for each Cargo workspace, started in the workspace's directory as a terminal there
 * would start it, nothing configured. Its problems come as it publishes them (and from `cargo check` as a file is
 * saved, as VS Code's do); hover, go to definition and completion are asked of it as they are wanted.
 */
object RustAnalyzer {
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

    private val servers = LockedMap<FilePath, Server>()
    private val starting = SynchronizedObject()

    init {
        // Each server is asked to exit with the IDE; one that does not ends as its input closes with the IDE's process.
        onProgramEnd { closeAll() }
    }

    /** Why the server for [file]'s workspace could not run, where it could not; null while it runs or before it starts. */
    fun failure(file: FilePath): String? = workspaceOf(file)?.let { servers[it]?.failure }

    // Library sources (a crate's from Cargo's registry, the standard library's) opened from a server's answers, and that server.
    private val lent = LockedMap<FilePath, Server>()

    /** The running server that analyses [file], started by [start]; null where none runs. */
    fun running(file: FilePath): Server? {
        val at = file
        lent[at]?.takeIf { it.alive }?.let { return it }
        if (isLibrary(at)) return null
        return workspaceOf(at)?.let { servers[it] }?.takeIf { it.alive }
    }

    /** The servers running for workspaces in [directory], or holding it. */
    fun runningIn(directory: FilePath): List<Server> {
        val at = directory
        return servers.entries.filter { (root, server) -> server.alive && (root.startsWith(at) || at.startsWith(root)) }.map { it.second }
    }

    /** Has [server] answer for [file], a library source it led to, as VS Code's rust-analyzer does: no server of its own. */
    fun lend(file: FilePath, server: Server) {
        val at = file
        if (isLibrary(at) || workspaceOf(at) == null) lent[at] = server
    }

    /**
     * The server analysing the Cargo workspace [file] is in, started as the first of its files opens; null outside a
     * Cargo package (rust-analyzer then reads the file alone, as VS Code's "detached file") and for a library source
     * no server led to. One that failed is started again only [RETRY_MILLIS] after it was started.
     */
    suspend fun start(file: FilePath): Server? = withContext(ditto.ide.ioDispatcher) {
        val at = file
        lent[at]?.let { return@withContext it.takeIf { it.alive } }
        if (isLibrary(at)) return@withContext null
        val root = workspaceOf(at) ?: return@withContext null
        synchronized(starting) {
            val old = servers[root]
            if (old != null && (old.alive || wallClockMillis() - old.startedAt < RETRY_MILLIS)) return@withContext old
            old?.close()
            Server(root).also { servers[root] = it; it.begin() }
        }
    }

    const val RETRY_MILLIS = 30_000L

    /** Variables the servers of a workspace root (and the Cargo runs they start) are given beside the IDE's own: none in the editor. */
    @Volatile
    var cargoEnvironment: (FilePath) -> Map<String, String> = { emptyMap() }

    /** How long after an edit its file's problems are asked for, so a burst of typing asks once. */
    const val ASK_PAUSE_MILLIS = LanguageServerClient.ASK_PAUSE_MILLIS

    /**
     * The rust-analyzer for the workspace at [root]: the one dittoCODE ships (`ditto.ide.rustAnalyzer`), as VS Code's
     * extension runs the one it ships, whatever the toolchain; else, in a dittoCODE that ships none (run from its build),
     * the toolchain's own (rustup's component, as the project's rust-toolchain file picks it); null where there is
     * neither. Not the toolchain's first: rustup's lags rust-analyzer's own releases by months, and every one up to
     * 1.100.1 never publishes its own errors once the workspace's build scripts have run (fixed in its 2026-11-02 release),
     * so errors would come only from `cargo check` on save. Macros are expanded by the toolchain's own proc-macro server
     * either way, which rust-analyzer finds in the toolchain, so they match its compiler.
     */
    fun command(root: FilePath): String? {
        Disk.property("ditto.ide.rustAnalyzer")?.takeIf { Disk.isFile(FilePath.of(it)) }?.let { return it }
        val toolchain = Programs.tool("rust-analyzer")
        val runs = Programs.run(listOf(toolchain, "--version"), root, NO_INSTALL, timeoutMillis = 20_000)?.exit == 0
        return toolchain.takeIf { runs }
    }

    /** What the toolchain's tools are started with, as rust-analyzer starts them: rustup never asked to install one. */
    internal val NO_INSTALL = mapOf("RUSTUP_AUTO_INSTALL" to "0")

    // Where Cargo keeps the crates it fetched and where rustup keeps the toolchains, with the standard library's sources.
    private val libraryRoots: List<FilePath> by lazy {
        val home = Disk.home
        val cargo = Disk.environment("CARGO_HOME")?.let(FilePath::of) ?: home.resolve(".cargo")
        val rustup = Disk.environment("RUSTUP_HOME")?.let(FilePath::of) ?: home.resolve(".rustup")
        listOf(cargo.resolve("registry"), cargo.resolve("git"), rustup.resolve("toolchains"))
    }

    private fun isLibrary(file: FilePath) = libraryRoots.any { file.startsWith(it) }

    private val workspaces = LockedMap<FilePath, FilePath>()

    /**
     * The directory of the workspace [file]'s package belongs to: as `cargo locate-project --workspace` finds it from
     * the file's directory, cached for each package's manifest.
     */
    fun workspaceOf(file: FilePath): FilePath? {
        val manifest = generateSequence(file.parent) { it.parent }.map { it.resolve("Cargo.toml") }.firstOrNull { Disk.isFile(it) } ?: return null
        val directory = manifest.parent!!
        return workspaces[manifest] ?: run {
            val ran = Programs.run(listOf(Programs.tool("cargo"), "locate-project", "--workspace", "--message-format", "plain"), directory, NO_INSTALL, timeoutMillis = 20_000)
            val out = ran?.out?.trim().orEmpty()
            if (ran == null || ran.exit != 0 || out.isEmpty()) directory
            // Cargo says it with every link followed: as the file's own path has it, where that comes through one.
            else FilePath.of(out).parent?.let { found -> generateSequence(directory) { it.parent }.firstOrNull { Disk.realPath(it) == found } ?: found } ?: directory
        }.also { workspaces[manifest] = it }
    }


    /** The kind of server rust-analyzer is: how it is started for a workspace and what it is told. */
    val KIND: ServerKind = object : ServerKind {
        override val name = "rust-analyzer"
        override fun languageId(file: FilePath) = "rust"
        override fun command(root: FilePath): List<String>? = RustAnalyzer.command(root)?.let { listOf(it) }
        override val notInstalled = "rust-analyzer is not installed: the project's toolchain has none (rustup component add rust-analyzer) and this dittoCODE ships none"
        override fun environment(root: FilePath) = NO_INSTALL + cargoEnvironment(root)
        override val initializationOptions: JsonElement = CLIENT_SETTINGS
        // rust-analyzer's own section gets what the editor itself needs; every other setting stays as rust-analyzer has it.
        override fun settings(section: String?): JsonElement = if (section == "rust-analyzer") CLIENT_SETTINGS else JsonNull
        override val experimental = buildJsonObject {
            put("serverStatusNotification", true)
            // Edits that name where the caret goes (the name an extracted function is given) say so, as VS Code takes them.
            put("snippetTextEdit", true)
            // The lenses' counts are the locations of its showReferences command, which it gives only to a client that runs one.
            putJsonObject("commands") { putJsonArray("commands") { add("rust-analyzer.showReferences") } }
        }
        override val reportsLoading = true
        override val semanticTypes get() = SEMANTIC_TYPES
        override val semanticModifiers get() = SEMANTIC_MODIFIERS
        override val semanticLanguage = "rust"
    }

    /** How Rust's documents reach rust-analyzer: one server for each Cargo workspace, a library source lent the one that led to it. */
    val ACCESS: ServerAccess = object : ServerAccess {
        override val analysisName = "Rust analysis"
        override fun running(file: FilePath) = RustAnalyzer.running(file)
        override suspend fun start(file: FilePath, documents: ditto.ide.CodeDocuments) = RustAnalyzer.start(file)
        override val retryMillis = RETRY_MILLIS
        override fun lend(file: FilePath, server: LanguageServerClient) { if (server is Server) RustAnalyzer.lend(file, server) }
        override fun keyMarks(lines: List<IntArray?>) = ditto.ide.code.languages.RustKeys.marks(lines)
        override suspend fun lenses(server: LanguageServerClient, file: FilePath) = (server as? Server)?.lenses(file)
        override suspend fun expandMacro(server: LanguageServerClient, file: FilePath, place: Place) = (server as? Server)?.expandMacro(file, place)

        // A build that cannot run is said once, by its cause, as a Gradle build that cannot be read is.
        override suspend fun follow(server: LanguageServerClient, documents: ditto.ide.CodeDocuments) {
            val rust = server as? Server ?: return
            rust.cause.collect { found ->
                if (found != null && rust.tell(found)) documents.tell("Cargo cannot build ${rust.root.name}: $found", Tone.Failed)
            }
        }
    }

    /** One rust-analyzer, for the workspace at [root]. */
    class Server internal constructor(root: FilePath) : LanguageServerClient(root, KIND) {
        private val savedLoading = LockedMap<FilePath, Unit>()

        // The version of each open file whose text is what is on disk: as opened, and as last saved.
        private val diskVersions = LockedMap<FilePath, Int>()

        // Its own errors the compiler refuted (it compiled their code clean as it is), moved with each edit; one whose code
        // is edited is taken away, and shows again as it is read anew. The lists are guarded by [refutedLock].
        private val refuted = LockedMap<FilePath, MutableList<Problem>>()
        private val refutedLock = SynchronizedObject()

        // Which files the compiler compiled clean, read as the first problems come and after each check.
        private val compiled = CompilerChecked(root)

        @Volatile
        private var compiledRead = false

        /**
         * Why the workspace's build cannot run, as a terminal in it says it ([BuildCause]); null where it runs. Asked of Cargo
         * once rust-analyzer, loaded, reports its health other than ok, and again as that report changes.
         */
        val cause = MutableStateFlow<String?>(null)

        // The health it last reported once loaded, the asking of Cargo for the cause it reports, and the cause last told.
        private var health: String? = null
        private var causing: Job? = null
        private val healthLock = SynchronizedObject()
        private val told = atomic<String?>(null)

        /** Whether [found] is a cause not yet told, for the one telling it: each new cause is told once, however many files show it. */
        fun tell(found: String): Boolean = told.getAndSet(found) != found

        /** How many of its `cargo check` runs have ended (each save starts one), as its progress reports them. */
        val checks = MutableStateFlow(0)

        override fun notified(method: String, params: JsonElement?) {
            if (method == "experimental/serverStatus") {
                val quiescent = (params as? JsonObject)?.get("quiescent")?.jsonPrimitive?.booleanOrNull == true
                loaded.value = quiescent
                note("status ${(params as? JsonObject)?.get("quiescent")}")
                if (quiescent) reported((params as JsonObject)["health"]?.jsonPrimitive?.content ?: "ok", params["message"]?.jsonPrimitive?.contentOrNull)
                // A save while it loads runs no `cargo check`: the load starts its checks afresh. Saved again once loaded.
                if (quiescent) for (file in savedLoading.keys) { savedLoading.remove(file); saved(file) }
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
            super.notified(method, params)
        }

        // Its health once loaded: other than ok, Cargo is asked why the build cannot run (rust-analyzer's message does not say).
        private fun reported(health: String, message: String?) {
          synchronized(healthLock) {
            val now = "$health $message"
            if (now == this.health) return
            this.health = now
            causing?.cancel()
            if (health == "ok") {
                causing = null
                cause.value = null
                told.value = null
                return
            }
            causing = scope.launch {
                val found = interruptible { BuildCause.of(root) }
                note("cause: $found")
                cause.value = found
                if (found == null) told.value = null
            }
          }
        }

        /**
         * [file]'s problems: `cargo check`'s always (those it publishes), and rust-analyzer's own reading of its text, less
         * three kinds of its errors:
         * - one where the compiler reports an error over the same code (said by both: the compiler's words are kept);
         * - one the compiler refuted: it compiled the file clean as it is on disk ([CompilerChecked.clean]) and the
         *   editor's text is that. A crate with any error is never clean, so no error of a crate that does not compile is
         *   refuted. A refuted error stays refuted while its code is unedited; edited, it shows until a check reads it;
         * - one in a file the compiler never read for this machine's target ([CompilerChecked.reached]: code for another
         *   system whose crate cannot be built here, a check stopped at a build script before it), which nothing here
         *   can confirm.
         */
        override fun shown(file: FilePath): List<Problem> {
            val compiler = published[file].orEmpty()
            val reading = own[file].orEmpty().filter { mine -> !mine.error || compiler.none { it.error && it.start <= mine.end && mine.start <= it.end } }
            val errors = reading.filter { it.error }
            if (errors.isNotEmpty() && !compiledRead) { compiled.read(); compiledRead = true }
            if (errors.isNotEmpty() && versions[file]?.let { it == diskVersions[file] } == true && compiled.clean(file)) {
                val list = refuted.getOrPut(file) { ArrayList() }
                synchronized(refutedLock) { for (e in errors) if (list.none { it.same(e) }) list += e }
            }
            val gone = refuted[file]?.let { list -> synchronized(refutedLock) { list.toList() } }.orEmpty()
            // A file the compiler never read for this machine's target (code for another system whose crate cannot be
            // built here, a check stopped at a build script before it): its reading can be neither confirmed nor refuted.
            val unconfirmable = errors.isNotEmpty() && !compiled.reached(file)
            val shown = reading.filter { mine -> !mine.error || (!unconfirmable && gone.none { it.same(mine) }) }
            if (shown.size != reading.size) note("problems ${file.name}: ${reading.size - shown.size} of rust-analyzer's errors ${if (unconfirmable) "unconfirmable: the compiler never read it" else "refuted by the compiler"}")
            return shown + compiler
        }

        private fun Problem.same(other: Problem) = start == other.start && end == other.end && message == other.message

        override fun opened(file: FilePath, text: String) {
            if (!alive) return
            diskVersions[file] = 1
            super.opened(file, text)
        }

        override fun changed(file: FilePath, change: TextChange) {
            if (versions[file] != null) {
                // Refuted errors move with the edit; one whose code it touched goes, and shows again as rust-analyzer reads it anew.
                refuted[file]?.let { list ->
                    synchronized(refutedLock) {
                        list.removeAll { it.end >= change.start && it.start <= change.oldEnd }
                        for (i in list.indices) list[i].let { list[i] = Problem(change.map(it.start), change.map(it.end), it.error, it.message) }
                    }
                }
            }
            super.changed(file, change)
        }

        /** Tells it [file] was saved, which runs `cargo check` over the workspace, as VS Code's rust-analyzer does. */
        override fun saved(file: FilePath) {
            if (!versions.containsKey(file)) return
            versions[file]?.let { diskVersions[file] = it }
            if (!loaded.value) savedLoading[file] = Unit
            if (!loaded.value) note("saved ${file.name} while it loads")
            super.saved(file)
        }

        override fun closed(file: FilePath) {
            diskVersions.remove(file)
            refuted.remove(file)
            super.closed(file)
        }

        /** The recursive expansion of the macro call round [place] (`rust-analyzer/expandMacro`): its name and code; null where it is in none. */
        suspend fun expandMacro(file: FilePath, place: Place): Pair<String, String>? {
            if (!started()) return null
            completed()
            val answer = server!!.request("rust-analyzer/expandMacro", at(file, place)) as? JsonObject ?: return null
            // Its name as rust-analyzer gives it, `square!`, without the `!`.
            val name = answer["name"]?.jsonPrimitive?.contentOrNull?.removeSuffix("!") ?: return null
            return name to (answer["expansion"]?.jsonPrimitive?.contentOrNull ?: return null)
        }

        /**
         * How many times each declaration in [file] is used, as its reference lenses count them (`textDocument/codeLens`, each
         * resolved by `codeLens/resolve`): one for each declaration it counts, in order; null where it gave no answer.
         */
        suspend fun lenses(file: FilePath): List<Lens>? {
            if (!started()) return null
            val server = server!!
            completed()
            val answer = server.request("textDocument/codeLens", buildJsonObject { put("textDocument", document(file)) }) as? JsonArray ?: return null
            // One after another: each is a search of the workspace, and all at once they take every thread rust-analyzer has,
            // so a completion asked meanwhile waits for them, and an edit until they have stopped.
            return answer.mapNotNull { item ->
                val lens = item as? JsonObject ?: return@mapNotNull null
                completed()
                val resolved = if (lens["command"] is JsonObject) lens else server.request("codeLens/resolve", lens, timeoutMillis = 20_000) as? JsonObject ?: return@mapNotNull null
                val command = resolved["command"] as? JsonObject ?: return@mapNotNull null
                if (command["command"]?.jsonPrimitive?.contentOrNull != "rust-analyzer.showReferences") return@mapNotNull null
                // Its arguments: the file, the declaration's name, and the places of its uses.
                val arguments = command["arguments"] as? JsonArray ?: return@mapNotNull null
                val uses = (arguments.getOrNull(2) as? JsonArray)?.size ?: return@mapNotNull null
                val name = (arguments.getOrNull(1) as? JsonObject)?.let(LanguageServer::place) ?: return@mapNotNull null
                Lens(LanguageServer.place(resolved["range"]!!.jsonObject["start"]!!), name, uses)
            }
        }
    }

    // The semantic token types and modifiers the client knows, as VS Code with rust-analyzer's extension knows them:
    // the protocol's, then those the extension adds (its package.json's semanticTokenTypes and semanticTokenModifiers).
    private val SEMANTIC_TYPES = ServerKind.PROTOCOL_SEMANTIC_TYPES + listOf(
        "angle", "arithmetic", "attribute", "attributeBracket", "bitwise", "boolean", "brace", "bracket", "builtinAttribute",
        "builtinType", "character", "colon", "comma", "comparison", "constParameter", "const", "derive", "deriveHelper", "dot",
        "escapeSequence", "formatSpecifier", "invalidEscapeSequence", "lifetime", "logical", "macroBang", "parenthesis",
        "procMacro", "punctuation", "selfKeyword", "selfTypeKeyword", "semicolon", "static", "toolModule", "typeAlias", "union",
        "unresolvedReference",
    )
    private val SEMANTIC_MODIFIERS = ServerKind.PROTOCOL_SEMANTIC_MODIFIERS + listOf(
        "attribute", "callable", "constant", "consuming", "controlFlow", "crateRoot", "injected", "intraDocLink", "library",
        "macro", "mutable", "procMacro", "public", "reference", "trait", "unsafe",
    )

    /** Stops every server, as the IDE closes. */
    fun closeAll() {
        for (server in servers.values) server.close()
        servers.clear()
    }
}
