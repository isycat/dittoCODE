package ditto.ide.plugins

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.Disk
import ditto.ide.LanguageModule
import ditto.ide.ServerDocumentAnalysis
import ditto.ide.code.CodeFormat
import ditto.ide.code.FoldingProvider
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.ProgramFormatter
import ditto.ide.code.Programs
import ditto.ide.code.languages.KeyGrammars
import ditto.ide.lsp.LanguageServers
import ditto.ide.lsp.ServerKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import toolkit.files.FilePath

/**
 * What a [plugin] brings the code editors: the languages it names that no module has ([languages]), each coloured by the
 * grammar it names and read by its language configuration, as VS Code reads them; and, for those and for languages the
 * editor has ([serves]), the language server and the formatter its `dittocode` section names.
 */
class PluginModule private constructor(
    val plugin: Plugin,
    languages: List<PluginLanguage>,
    private val adds: Set<String>,
    private val servers: Map<String, LanguageServers>,
    private val formatters: Map<String, CodeFormat.Formatter>,
) : LanguageModule(*languages.toTypedArray()) {
    // Named by its plugin, as it may bring no language of its own.
    override val id: String get() = "plugin-${plugin.directory.name}"
    override val name: String get() = plugin.name
    override val formatting: String? get() = formatters.values.firstOrNull()?.let { "Formatted with ${it.name}" }

    override fun serves(language: Language): Boolean = language in languages || language.id in adds

    override fun formatter(language: Language): CodeFormat.Formatter? = formatters[language.id]

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
        servers[document.editor.language.id]?.let { ServerDocumentAnalysis(document, documents, scope, marks, it) }

    /** The servers of [language] it names; null where it names none. */
    fun servers(language: Language): LanguageServers? = servers[language.id]

    override fun toString(): String = "plugin ${plugin.name}"

    companion object {
        /** [plugin]'s module, given the languages the program's own modules have ([known]); null where it brings nothing to the code editors. */
        fun of(plugin: Plugin, known: List<Language>): PluginModule? {
            val manifest = plugin.manifest
            val knownIds = known.mapTo(HashSet()) { it.id }
            val own = manifest.contributes("languages").mapNotNull { entry ->
                val id = entry.string("id") ?: return@mapNotNull null
                if (id in knownIds) null else id to entry
            }
            // VS Code reads several entries of one language as one: the first names it, each adds to it.
            val languages = own.groupBy({ it.first }, { it.second }).map { (id, entries) -> PluginLanguage.of(plugin, id, entries) }
            val ours = manifest["dittocode"] as? JsonObject
            val servers = HashMap<String, LanguageServers>()
            for (entry in ours.entries("languageServers")) {
                val kind = PluginServer.of(plugin, entry) ?: continue
                val each = LanguageServers(kind, "${kind.name}'s analysis")
                for (id in kind.languages) servers.getOrPut(id) { each }
            }
            val formatters = HashMap<String, CodeFormat.Formatter>()
            for (entry in ours.entries("formatters")) {
                val command = entry.strings("command").takeIf { it.isNotEmpty() } ?: continue
                val name = entry.string("name") ?: command.first().substringAfterLast('/').substringAfterLast('\\')
                val formatter = ProgramFormatter(name) { path, indent -> command.map { expand(it, path, indent) }.let { listOf(plugin.program(it.first())) + it.drop(1) } }
                for (id in entry.strings("languages")) formatters.getOrPut(id) { formatter }
            }
            // A language the editor has or another plugin brings, whichever is read first.
            val adds = servers.keys + formatters.keys
            if (languages.isEmpty() && servers.isEmpty() && formatters.isEmpty()) return null
            return PluginModule(plugin, languages, adds, servers, formatters)
        }

        /** [argument] with VS Code's formatting options in it: `${file}`, `${tabSize}`, `${insertSpaces}`. */
        private fun expand(argument: String, path: FilePath?, indent: String): String = argument
            .replace("\${file}", path?.text ?: "untitled")
            .replace("\${tabSize}", (if (indent == "\t") 4 else indent.length).toString())
            .replace("\${insertSpaces}", (indent != "\t").toString())
    }
}

/** A language a plugin brings, as its `contributes.languages` entries and its language configuration say. */
class PluginLanguage private constructor(
    id: String,
    name: String,
    extensions: List<String>,
    override val fileNames: List<String>,
    override val lineComment: String?,
    override val blockComment: Pair<String, String>?,
    override val brackets: String,
    override val quotes: String,
    override val surrounds: String,
    override val folding: FoldingProvider?,
    private val increaseIndent: Regex?,
) : Language(id, name, *extensions.toTypedArray()) {
    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)

    override fun indentsAfter(before: String): Boolean = increaseIndent?.containsMatchIn(before) ?: super.indentsAfter(before)

    companion object {
        /** Language [id] of [plugin], from its [entries] in `contributes.languages`. */
        fun of(plugin: Plugin, id: String, entries: List<JsonObject>): PluginLanguage {
            val name = entries.firstNotNullOfOrNull { it.strings("aliases").firstOrNull() } ?: id
            val extensions = entries.flatMap { it.strings("extensions") }.map { it.removePrefix(".").lowercase() }.distinct()
            val fileNames = entries.flatMap { it.strings("filenames") }.distinct()
            val configuration = entries.firstNotNullOfOrNull { it.string("configuration") }?.let { path ->
                Disk.text(plugin.file(path))?.let { text -> runCatching { Plugins.READER.parseToJsonElement(text.trimStart('﻿')).jsonObject }.getOrNull() }
            } ?: JsonObject(emptyMap())
            val comments = configuration["comments"] as? JsonObject
            // VS Code takes `"lineComment": "//"` and, since 1.92, `"lineComment": { "comment": "//" }`.
            val line = comments?.get("lineComment")?.let { (it as? JsonObject)?.string("comment") ?: it.text() }
            val block = comments?.get("blockComment").pairs().firstOrNull()
                ?: (comments?.get("blockComment") as? JsonArray)?.mapNotNull { it.text() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
            val brackets = (configuration["brackets"] as? JsonArray)?.mapNotNull { (it as? JsonArray)?.mapNotNull { e -> e.text() }?.takeIf { p -> p.size == 2 }?.let { p -> p[0] to p[1] } }.orEmpty()
            val single = brackets.filter { (open, close) -> open.length == 1 && close.length == 1 }
            val closing = configuration["autoClosingPairs"].pairs()
            val quotes = closing.filter { (open, close) -> open == close && open.length == 1 && open[0] in QUOTES }.joinToString("") { it.first }
            val surrounding = configuration["surroundingPairs"].pairs()
            val surrounds = surrounding.filter { (open, close) -> open == close && open.length == 1 && open[0] !in quotes }.joinToString("") { it.first }
            val folding = configuration["folding"] as? JsonObject
            val markers = (folding?.get("markers") as? JsonObject)?.let { m ->
                val start = (m["start"])?.text()?.let(::regex)
                val end = (m["end"])?.text()?.let(::regex)
                if (start != null && end != null) start to end else null
            }
            val offSide = (folding?.get("offSide") as? JsonPrimitive)?.content == "true"
            val increase = ((configuration["indentationRules"] as? JsonObject)?.get("increaseIndentPattern"))?.let { it.text() ?: (it as? JsonObject)?.string("pattern") }?.let(::regex)
            return PluginLanguage(
                id, name, extensions, fileNames, line, block,
                single.joinToString("") { it.first + it.second }, quotes, surrounds,
                IndentFolding(offSide = offSide, markers = markers), increase,
            )
        }

        private const val QUOTES = "\"'`"

        /** A pattern of a language configuration (JavaScript's syntax, which Kotlin's reads alike for these); null where it does not read. */
        private fun regex(pattern: String): Regex? = runCatching { Regex(pattern) }.getOrNull()

        /** Pairs written as `["{", "}"]` or `{ "open": "{", "close": "}" }`. */
        private fun JsonElement?.pairs(): List<Pair<String, String>> = (this as? JsonArray)?.mapNotNull { each ->
            when (each) {
                is JsonArray -> each.mapNotNull { it.text() }.takeIf { it.size == 2 }?.let { it[0] to it[1] }
                is JsonObject -> { val open = each.string("open"); val close = each.string("close"); if (open != null && close != null) open to close else null }
                else -> null
            }
        }.orEmpty()
    }
}

/** A language server a plugin names in `dittocode.languageServers`, for the [languages] it serves. */
internal class PluginServer private constructor(
    private val plugin: Plugin,
    override val name: String,
    val languages: List<String>,
    private val command: List<String>,
    override val initializationOptions: JsonElement?,
    private val settings: JsonObject?,
) : ServerKind {
    override fun languageId(file: FilePath): String = Language.forFile(file.name).id.takeIf { it in languages } ?: languages.first()

    override fun command(root: FilePath): List<String>? = plugin.program(command.first()).takeIf { found(it) }?.let { listOf(it) + command.drop(1) }

    override val notInstalled: String get() = "$name is not installed: ${plugin.name} runs `${command.first()}`, which is not on the PATH"

    override fun settings(section: String?): JsonElement {
        if (section == null) return settings ?: JsonNull
        var at: JsonElement = settings ?: return JsonNull
        for (part in section.split('.')) at = (at as? JsonObject)?.get(part) ?: return (settings[section] ?: JsonNull)
        return at
    }

    override val semanticLanguage: String get() = languages.first()

    private fun found(program: String): Boolean = Disk.isFile(FilePath.of(program)) || (Disk.windows && (Disk.isFile(FilePath.of("$program.exe")) || Disk.isFile(FilePath.of("$program.cmd"))))

    companion object {
        fun of(plugin: Plugin, entry: JsonObject): PluginServer? {
            val command = entry.strings("command").takeIf { it.isNotEmpty() } ?: return null
            val languages = entry.strings("languages").takeIf { it.isNotEmpty() } ?: return null
            val name = entry.string("name") ?: command.first().substringAfterLast('/').substringAfterLast('\\')
            return PluginServer(plugin, name, languages, command, entry["initializationOptions"], entry["settings"] as? JsonObject)
        }
    }
}

/** The program [command] names: a file of the plugin's where it starts `./`, else found on the `PATH` as a terminal finds it. */
internal fun Plugin.program(command: String): String =
    if (command.startsWith("./") || command.startsWith(".\\")) Programs.tool(file(command.substring(2)).text) else Programs.tool(command)

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.string(key: String): String? = this[key].text()

internal fun JsonObject.strings(key: String): List<String> = when (val value = this[key]) {
    is JsonArray -> value.mapNotNull { it.text() }
    is JsonPrimitive -> listOfNotNull(value.text())
    else -> emptyList()
}

internal fun JsonObject.contributes(kind: String): List<JsonObject> = ((this["contributes"] as? JsonObject)?.get(kind) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

internal fun JsonObject?.entries(kind: String): List<JsonObject> = (this?.get(kind) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
