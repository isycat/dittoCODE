package ditto.ide.slang

import ditto.ide.Disk
import ditto.ide.lsp.LanguageServerClient
import ditto.ide.lsp.LanguageServers
import ditto.ide.lsp.ServerKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import toolkit.files.FilePath

/**
 * Slang's problems as VS Code's Slang extension shows them: from slangd, Slang's own language server, the release
 * dittoCODE ships (`ditto.ide.slangd`, as the extension ships one), one server for each project, started in the
 * project's directory, every setting as the extension has it by default. It finds a shader's modules in the project's
 * directories, as it does for VS Code's workspace. Where no slangd ships (a program embedding the IDE module without
 * one), Slang shows none.
 */
object Slangd {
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

    /** The kind of server slangd is. */
    val KIND: ServerKind = object : ServerKind {
        override val name = "slangd"
        override fun languageId(file: FilePath) = "slang"
        override fun command(root: FilePath): List<String>? = Slangd.command()?.let { listOf(it) }
        override fun settings(section: String?): JsonElement = DEFAULTS[section] ?: JsonNull
        // The problems it publishes, as the extension shows them.
        override val asksProblems = false
    }

    private val servers = LanguageServers(KIND)

    /** The slangd dittoCODE ships; null where none does. */
    fun command(): String? = Disk.property("ditto.ide.slangd")?.takeIf { Disk.isFile(FilePath.of(it)) }

    /**
     * The server for the project at [root], started as the first of its shaders opens; one that stopped is started
     * again only [RETRY_MILLIS] after it was started. Null where no slangd ships.
     */
    suspend fun start(root: FilePath): LanguageServerClient? = if (command() == null) null else servers.startIn(root)

    const val RETRY_MILLIS = LanguageServers.RETRY_MILLIS

    /** Stops every server, as the IDE closes. */
    fun closeAll() = servers.closeAll()
}
