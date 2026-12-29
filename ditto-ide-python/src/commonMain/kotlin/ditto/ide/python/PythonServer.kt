package ditto.ide.python

import ditto.ide.AsyncAssistance
import ditto.ide.AsyncDiagnostics
import ditto.ide.CodeIntelligence
import ditto.ide.CodeOffer
import ditto.ide.CodeSymbolKind
import ditto.ide.code.CodeMark
import ditto.ide.code.Place
import ditto.ide.code.TextChange
import ditto.ide.code.completionMatches
import ditto.ide.code.findProgram
import ditto.ide.ioDispatcher
import ditto.ide.lsp.LanguageServerClient
import ditto.ide.lsp.ServerKind
import ditto.ide.schema.wallClockMillis
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add
import toolkit.files.FilePath

/**
 * Python's language server: the first there is of Pyright, basedpyright, ty, python-lsp-server and Jedi's, in the
 * project's environment or on the `PATH`, told of that environment so it knows what is installed there. For [blocks] of a
 * document it reads their one text and none of the files beside it but those the text imports.
 */
internal class PythonServer(private val root: FilePath?, private val blocks: Boolean = false) : ServerKind {
    override val name = "Python's language server"
    override val notInstalled get() = "No Python language server is installed. Install one with: pip install pyright"
    override val semanticLanguage get() = "python"
    override fun languageId(file: FilePath) = "python"

    // One in the project's environment was put there for it: before any on the PATH.
    override fun command(root: FilePath): List<String>? {
        fun first(find: (String) -> String?) = SERVERS.firstNotNullOfOrNull { (program, arguments) -> find(program)?.let { listOf(it) + arguments } }
        return PythonRunner.environments(root).firstNotNullOfOrNull { environment -> first { PythonRunner.programIn(environment, it) } } ?: first(::findProgram)
    }

    // The environment a terminal there has once it is activated: what ty and Jedi read.
    override fun environment(root: FilePath): Map<String, String> =
        PythonRunner.environments(root).firstOrNull()?.let { mapOf("VIRTUAL_ENV" to ditto.ide.code.Programs.systemPath(it)) }.orEmpty()

    override val initializationOptions: JsonElement? get() = if (blocks) buildJsonObject { put("pylsp", pylsp) } else null

    override fun settings(section: String?): JsonElement = when (section) {
        "python" -> buildJsonObject {
            PythonRunner.commands(root).firstOrNull()?.let { put("pythonPath", it.single()) }
            put("analysis", analysis)
        }
        "python.analysis", "basedpyright.analysis" -> analysis
        "basedpyright" -> buildJsonObject { put("analysis", analysis) }
        "pylsp" -> if (blocks) pylsp else JsonNull
        else -> JsonNull
    }

    private val analysis: JsonObject = buildJsonObject {
        put("diagnosticMode", "openFilesOnly")
        // As VS Code has it: code that runs is not marked for its types unless the project's own configuration asks.
        put("typeCheckingMode", "off")
        putJsonObject("diagnosticSeverityOverrides") { put("reportUndefinedVariable", "error") }
        put("autoSearchPaths", true)
        put("useLibraryCodeForTypes", true)
        if (blocks) {
            put("autoImportCompletions", false)
            putJsonArray("include") { add(BLOCKS) }
        }
    }

    /** What a style guide says of a file is not said of blocks. */
    private val pylsp: JsonObject get() = buildJsonObject {
        putJsonObject("plugins") { for (style in listOf("pycodestyle", "mccabe", "pydocstyle")) putJsonObject(style) { put("enabled", false) } }
    }

    companion object {
        /** The servers and what each is started with, first the one to take. */
        private val SERVERS = listOf(
            "pyright-langserver" to listOf("--stdio"), "basedpyright-langserver" to listOf("--stdio"), "ty" to listOf("server"),
            "pylsp" to emptyList(), "jedi-language-server" to emptyList(),
        )

        /** The file a document's blocks are to the server, which is never written. */
        const val BLOCKS = "markdown_blocks.py"
    }
}

/**
 * Completion and problems in the blocks of a document in [directory], from [PythonServer], started as it is first asked
 * for something and ended with the document. Where no server is installed there is nothing, and nothing says so.
 */
internal class PythonBlocks(private val directory: FilePath) : CodeIntelligence, AsyncAssistance, AsyncDiagnostics, AutoCloseable {
    private val file = directory.resolve(PythonServer.BLOCKS)
    private val telling = Mutex()
    private var client: LanguageServerClient? = null
    private var closed = false

    /** The text the server has, and when it was told it. */
    private var told: String? = null
    private var toldAt = 0L

    override val answers: Boolean get() = true

    /** Tells the server [text], started where it is not; null where there is none. */
    private suspend fun tell(text: String): LanguageServerClient? = telling.withLock {
        if (closed) return null
        val server = client ?: withContext(ioDispatcher) { LanguageServerClient(directory, PythonServer(directory, blocks = true)).also { it.begin() } }.also { client = it }
        // One closed meanwhile ends what was started for it.
        if (closed) server.close()
        if (!server.started()) return null
        val whole = PRELUDE + text
        val had = told
        if (had == whole) return server
        toldAt = wallClockMillis()
        if (had == null) server.opened(file, whole) else server.changed(file, TextChange(Place(0, 0), had, whole))
        told = whole
        server
    }

    /** What passed between the server and the blocks lately, for a test that fails. */
    internal fun notes(): String = client?.let { it.failure.orEmpty() + "\n" + it.notes() }.orEmpty()

    override suspend fun offers(text: String, wordStart: Int, offset: Int): List<CodeOffer> {
        val server = tell(text) ?: return emptyList()
        val line = text.substring(0, offset).count { it == '\n' }
        val place = Place(line + PRELUDE_LINES, offset - (text.lastIndexOf('\n', offset - 1) + 1))
        val typed = text.substring(wordStart, offset)
        return server.completion(file, place)
            // One that brings an import would write it into another block, or none.
            .filter { it.extraEdits.isEmpty() && completionMatches(it.label, typed) }
            .map { CodeOffer(it.label, KINDS[it.kind] ?: CodeSymbolKind.PROPERTY, it.detail, it.insert, it.caret) }
    }

    override suspend fun describe(text: String, offset: Int): String? = null

    override suspend fun diagnostics(text: String): List<CodeMark> {
        val server = tell(text) ?: return emptyList()
        // Said some time after the text is told: the first of it, and what follows close behind.
        withTimeoutOrNull(SAID_WITHIN_MS) {
            while (server.lastPublished < toldAt) delay(POLL_MS)
            while (wallClockMillis() - server.lastPublished < SETTLED_MS) delay(POLL_MS)
        } ?: return emptyList()
        return server.problems(file).value.filter { it.start.line >= PRELUDE_LINES && it.code !in FINE_IN_BLOCKS }
            .map { CodeMark(up(it.start), up(it.end), it.error, it.message) }
    }

    private fun up(place: Place) = Place(place.line - PRELUDE_LINES, place.column)

    override fun close() {
        closed = true
        client?.close()
    }

    private companion object {
        /** What blocks have beside Python's own ([PYTHON_DRIVER]), declared above them. */
        const val PRELUDE = "def markdown(text): ...\n"
        const val PRELUDE_LINES = 1

        /** Rules a notebook breaks as it should: a block ends with a value, and one run anew declares a name again. */
        val FINE_IN_BLOCKS = setOf("reportUnusedExpression", "reportRedeclaration")

        const val SAID_WITHIN_MS = 30_000L
        const val SETTLED_MS = 150L
        const val POLL_MS = 20L

        /** The protocol's kinds of completion as the list marks them. */
        val KINDS = mapOf(
            2 to CodeSymbolKind.FUNCTION, 3 to CodeSymbolKind.FUNCTION, 4 to CodeSymbolKind.FUNCTION, 5 to CodeSymbolKind.PROPERTY,
            6 to CodeSymbolKind.LOCAL, 7 to CodeSymbolKind.CLASS, 8 to CodeSymbolKind.INTERFACE, 9 to CodeSymbolKind.OBJECT,
            10 to CodeSymbolKind.PROPERTY, 13 to CodeSymbolKind.ENUM, 14 to CodeSymbolKind.KEYWORD, 22 to CodeSymbolKind.CLASS,
        )
    }
}
