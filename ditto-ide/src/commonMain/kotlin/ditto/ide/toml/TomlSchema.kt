package ditto.ide.toml

import ditto.ide.schema.SchemaError
import ditto.ide.schema.SchemaRegistry
import ditto.ide.schema.SchemaSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ditto.ide.schema.SchemaUri
import ditto.ide.schema.fileUri
import ditto.ide.EditorSettings
import ditto.ide.code.SharedMap
import ditto.ide.schema.wallClockMillis
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import toolkit.files.FilePath

/**
 * A TOML document checked against its JSON Schema, as Taplo (Even Better TOML) checks it: the schema a `#:schema`
 * directive among the comments before its first key names, else its root's `$schema` string, else SchemaStore's
 * catalog's for its file name; the document read as the JSON Taplo makes of it (dates and times as their text), and
 * each error marked on the key (or value) it is about.
 */
object TomlSchema {
    /** The schema [syntax] (of the file at [file], where it has one) names for itself; null where it names none. */
    fun named(syntax: TomlSyntax, tables: TomlTables, file: FilePath?): SchemaUri? {
        val first = syntax.statements.firstOrNull()?.start ?: syntax.text.length
        for (comment in syntax.comments) {
            if (comment.start >= first) break
            val text = syntax.text.subSequence(comment.start, comment.end).toString()
            if (!text.startsWith("#:schema")) continue
            val value = text.removePrefix("#:schema").trim()
            if (value.isEmpty() || !text.removePrefix("#:schema").startsWith(" ")) continue
            return reference(value, file)
        }
        val field = (tables.root["\$schema"] as? TomlTables.Leaf)?.value as? TomlSyntax.StringValue ?: return null
        return reference(field.value, file)
    }

    /**
     * Whether [text] may name its own schema ([named]): a `#:schema` comment or a `"$schema"` key in its root table,
     * before its first header. Read without parsing, so a large file with neither costs one pass over its root table,
     * a file with headers only the lines before them. True may be wrong (the words in a string); false never is.
     */
    fun mayName(text: CharSequence): Boolean {
        var depth = 0
        var i = 0
        var lineStart = true
        val n = text.length
        fun at(from: Int, word: String): Boolean = from + word.length <= n && word.indices.all { text[from + it] == word[it] }
        while (i < n) {
            val c = text[i]
            when {
                c == '\n' -> { lineStart = true; i++; continue }
                c == ' ' || c == '\t' || c == '\r' -> { i++; continue }
                c == '#' -> {
                    if (at(i, "#:schema")) return true
                    while (i < n && text[i] != '\n') i++
                    continue
                }
                c == '[' && depth == 0 && lineStart -> return false
                c == '[' || c == '{' -> depth++
                c == ']' || c == '}' -> depth = (depth - 1).coerceAtLeast(0)
                c == '"' || c == '\'' -> {
                    if (at(i, "\"\$schema\"") || at(i, "'\$schema'")) return true
                    val quote = c.toString().repeat(3)
                    if (at(i, quote)) {
                        // A multi-line string: on to its closing three quotes.
                        i += 3
                        while (i < n && !at(i, quote)) i += if (c == '"' && text[i] == '\\') 2 else 1
                        i += 3
                    } else {
                        i++
                        while (i < n && text[i] != c && text[i] != '\n') i += if (c == '"' && text[i] == '\\') 2 else 1
                        i++
                    }
                    lineStart = false
                    continue
                }
            }
            lineStart = false
            i++
        }
        return false
    }

    /** [value] as Taplo reads a schema reference: a URL, else a path, absolute or from [file]'s directory. */
    internal fun reference(value: String, file: FilePath?): SchemaUri? {
        runCatching { SchemaUri(value) }.getOrNull()?.takeIf { it.isAbsolute && (it.scheme?.length ?: 0) > 1 }?.let { return it }
        val path = FilePath.of(value)
        return fileUri(if (path.isAbsolute) path else file?.parent?.resolve(path) ?: return null)
    }

    /**
     * The schema for [file], as Taplo's priorities order them: the one it names, else its Taplo configuration's
     * ([tomlConfigSchema]), else the catalog's for its name; null where there is none, or where its configuration
     * turns schemas off for it (`schema = { enabled = false }`, as `taplo lint` reads it).
     */
    fun of(syntax: TomlSyntax, tables: TomlTables, file: FilePath?, source: SchemaSource, fetch: Boolean = true): SchemaUri? {
        val config = file?.let { runCatching { tomlConfigSchema(it) }.getOrNull() }
        if (config?.off == true) return null
        return named(syntax, tables, file) ?: config?.uri ?: file?.let { source.forFile(it, fetch = fetch)?.url }
    }

    /** The document's JSON, as Taplo's DOM serializes: tables as objects, arrays, dates and times as their text. */
    fun json(node: TomlTables.Node): JsonElement = when (node) {
        is TomlTables.Table -> JsonObject(node.entries.mapValues { json(it.value) })
        is TomlTables.Array -> JsonArray(node.items.map(::json))
        is TomlTables.Leaf -> when (val v = node.value) {
            is TomlSyntax.StringValue -> JsonPrimitive(v.value)
            is TomlSyntax.IntegerValue -> JsonPrimitive(v.value)
            is TomlSyntax.FloatValue -> if (v.value.isFinite()) JsonPrimitive(v.value) else JsonNull
            is TomlSyntax.BoolValue -> JsonPrimitive(v.value)
            is TomlSyntax.DateTimeValue -> JsonPrimitive(v.text)
            else -> JsonNull
        }
    }

    /** What [tables] break of the schema at [uri], read by [registry], each at the key or value it is about. */
    fun problems(tables: TomlTables, registry: SchemaRegistry, uri: SchemaUri): List<TomlError> {
        val errors = runCatching { registry.validate(json(tables.root), uri) }.getOrElse { return emptyList() }
        return errors.mapNotNull { error -> place(tables.root, error)?.let { (start, end) -> TomlError(start, end, error.message) } }
    }

    /**
     * Where [error] is: a value's own range, a key not allowed and a table or array by its key (or the nearest key
     * above it); an unreadable value's errors are its own error's.
     */
    private fun place(root: TomlTables.Node, error: SchemaError): Pair<Int, Int>? {
        var node = root
        var marked: Pair<Int, Int>? = null
        for (step in error.path) {
            node = when (node) {
                is TomlTables.Table -> node[step as? String ?: return marked] ?: return marked
                is TomlTables.Array -> node.items.getOrNull(step as? Int ?: return marked) ?: return marked
                is TomlTables.Leaf -> return marked
            }
            node.key?.let { marked = it.start to it.end }
        }
        if (node is TomlTables.Leaf) {
            if (node.value is TomlSyntax.Invalid) return null
            if (error.keyword !in KEY_KEYWORDS || node.key == null) return node.value.start to node.value.end
        }
        return marked ?: (0 to 0)
    }

    /** The keywords whose errors are about a key itself. */
    private val KEY_KEYWORDS = setOf("additionalProperties", "unevaluatedProperties", "propertyNames")

    /** A completion offer: what the list shows, what it puts in, and the schema's word on it. */
    class Offer(val label: String, val insert: String, val detail: String)

    /** What completes at an offset: the offers, from where the word they replace starts. */
    class Offers(val from: Int, val offers: List<Offer>, val keys: Boolean)

    /** The path of the table [lineStart]'s line is in: its header's keys, an array of tables' last item by its index. */
    private fun tablePath(syntax: TomlSyntax, lineStart: Int): List<Any> {
        val header = syntax.statements.lastOrNull { it is TomlSyntax.Header && it.end <= lineStart } as? TomlSyntax.Header ?: return emptyList()
        val path = ArrayList<Any>(header.key.parts.map { it.name })
        if (header.array) {
            val name = header.key.toString()
            path += syntax.statements.count { it is TomlSyntax.Header && it.array && it.end <= header.end && it.key.toString() == name } - 1
        }
        return path
    }

    private const val NAME = "[A-Za-z0-9_\\-]*"
    private const val PART = "(?:[A-Za-z0-9_\\-]+|\"[^\"]*\"|'[^']*')"
    private val HEADER = Regex("""^\s*\[\[?\s*((?:$PART\s*\.\s*)*)($NAME)$""")
    private val KEY = Regex("""^\s*((?:$PART\s*\.\s*)*)($NAME)$""")
    private val VALUE = Regex("""^\s*((?:$PART\s*\.\s*)*$PART)\s*=\s*(.*)$""")
    private val INLINE_KEY = Regex("""[{,]\s*((?:$PART\s*\.\s*)*)($NAME)$""")
    private val INLINE_VALUE = Regex("""[{,]\s*((?:$PART\s*\.\s*)*$PART)\s*=\s*("[^"]*|$NAME)$""")
    private val SCALAR = Regex("""^("[^"]*|$NAME)$""")

    /** A dotted key as written, its parts unquoted. */
    private fun parts(dotted: String): List<String> = Regex(PART).findAll(dotted).map { it.value.removeSurrounding("\"").removeSurrounding("'") }.toList()

    /**
     * What completes at [offset] of [syntax]'s text from the schemas [at] gives for a path: in a header the tables, at a
     * line's start or in an inline table the keys not there yet, after `=` the values the schema names (`enum`,
     * `const`, booleans, `default`). Null where none, or inside a string the schema names no values for.
     */
    fun offers(syntax: TomlSyntax, tables: TomlTables, offset: Int, at: (List<Any>) -> List<JsonObject>): Offers? {
        val text = syntax.text
        val lineStart = (offset - 1 downTo 0).firstOrNull { text[it] == '\n' }?.plus(1) ?: 0
        val before = text.subSequence(lineStart, offset).toString()
        val base = tablePath(syntax, lineStart)
        HEADER.find(before)?.let { m ->
            val path = parts(m.groupValues[1])
            return keys(at(path), offset - m.groupValues[2].length, existing = null)
        }
        KEY.find(before)?.let { m ->
            val path = base + parts(m.groupValues[1])
            return keys(at(path), offset - m.groupValues[2].length, existing = node(tables.root, path) as? TomlTables.Table)
        }
        val pair = VALUE.find(before) ?: return null
        val path = base + parts(pair.groupValues[1])
        val rest = pair.groupValues[2]
        if (rest.startsWith("{")) {
            // One inline table on the line: its keys, and its keys' values.
            INLINE_VALUE.find(rest)?.let { m -> return values(at(path + parts(m.groupValues[1])), offset - m.groupValues[2].length) }
            INLINE_KEY.find(rest)?.let { m ->
                val inner = path + parts(m.groupValues[1])
                return keys(at(inner), offset - m.groupValues[2].length, existing = node(tables.root, inner) as? TomlTables.Table)
            }
            return null
        }
        val m = SCALAR.find(rest) ?: return null
        return values(at(path), offset - m.groupValues[1].length)
    }

    private fun node(root: TomlTables.Node, path: List<Any>): TomlTables.Node? = path.fold(root as TomlTables.Node?) { node, step ->
        when (node) {
            is TomlTables.Table -> node[step as? String ?: return null]
            is TomlTables.Array -> node.items.getOrNull(step as? Int ?: return null)
            else -> null
        }
    }

    private fun keys(schemas: List<JsonObject>, from: Int, existing: TomlTables.Table?): Offers? {
        val seen = LinkedHashMap<String, Offer>()
        for (schema in schemas) (schema["properties"] as? JsonObject)?.forEach { (name, sub) ->
            if (name in seen || existing?.entries?.containsKey(name) == true) return@forEach
            val label = if (BARE.matches(name)) name else "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            seen[name] = Offer(label, label, summary(sub as? JsonObject))
        }
        return seen.takeIf { it.isNotEmpty() }?.let { Offers(from, it.values.toList(), keys = true) }
    }

    private fun values(schemas: List<JsonObject>, from: Int): Offers? {
        val seen = LinkedHashMap<String, Offer>()
        fun add(value: JsonElement, detail: String) {
            val toml = toml(value) ?: return
            if (toml !in seen) seen[toml] = Offer(toml, toml, detail)
        }
        for (schema in schemas) {
            (schema["enum"] as? JsonArray)?.forEach { add(it, summary(schema)) }
            schema["const"]?.let { add(it, summary(schema)) }
            val types = schema["type"].let { t -> (t as? JsonArray)?.map { (it as? JsonPrimitive)?.content } ?: listOf((t as? JsonPrimitive)?.content) }
            if ("boolean" in types) { add(JsonPrimitive(true), ""); add(JsonPrimitive(false), "") }
            schema["default"]?.let { add(it, "default") }
        }
        return seen.takeIf { it.isNotEmpty() }?.let { Offers(from, it.values.toList(), keys = false) }
    }

    /** A JSON scalar as TOML writes it; null for anything else. */
    private fun toml(value: JsonElement): String? = when {
        value is JsonPrimitive && value.isString -> "\"" + value.content.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        value is JsonPrimitive && value !is JsonNull -> value.content
        else -> null
    }

    private val BARE = Regex("[A-Za-z0-9_\\-]+")

    /** A schema's word on itself in one line: its title, else its description's first sentence. */
    private fun summary(schema: JsonObject?): String {
        val title = (schema?.get("title") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (!title.isNullOrBlank()) return title
        val description = (schema?.get("description") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return ""
        return description.lineSequence().first().substringBefore(". ").trim().removeSuffix(".")
    }

    /** The path of the key at [offset] in [syntax] (a header's or a pair's, in an inline table too); null where none. */
    fun keyPathAt(syntax: TomlSyntax, offset: Int): List<Any>? {
        fun inKey(key: TomlSyntax.Key, prefix: List<Any>): List<Any>? {
            val i = key.parts.indexOfFirst { offset >= it.start && offset <= it.end }
            return if (i < 0) null else prefix + key.parts.take(i + 1).map { it.name }
        }
        fun inPair(pair: TomlSyntax.Pair, prefix: List<Any>): List<Any>? {
            inKey(pair.key, prefix)?.let { return it }
            val value = pair.value as? TomlSyntax.InlineTable ?: return null
            if (offset < value.start || offset > value.end) return null
            val inner = prefix + pair.key.parts.map { it.name }
            return value.pairs.firstNotNullOfOrNull { inPair(it, inner) }
        }
        for (statement in syntax.statements) {
            if (offset < statement.start || offset > statement.end) continue
            return when (statement) {
                is TomlSyntax.Header -> inKey(statement.key, emptyList())
                is TomlSyntax.Pair -> {
                    val lineStart = (statement.start - 1 downTo 0).firstOrNull { syntax.text[it] == '\n' }?.plus(1) ?: 0
                    inPair(statement, tablePath(syntax, lineStart))
                }
                else -> null
            }
        }
        return null
    }

    /**
     * Hover text for a key from its schemas, as Taplo shows it: each title, then its description (`markdownDescription`
     * first). The tip shows plain text: the Markdown read as it renders, its paragraphs' lines joined, a link by its text.
     */
    fun hover(schemas: List<JsonObject>): String? {
        val parts = schemas.mapNotNull { schema ->
            val title = (schema["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val description = ((schema["markdownDescription"] ?: schema["description"]) as? JsonPrimitive)?.takeIf { it.isString }?.content
            listOfNotNull(title, description?.let(::plain)).joinToString("\n\n").takeIf { it.isNotEmpty() }
        }.distinct()
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    /** [markdown] as the text it renders to: soft line breaks as spaces, blocks apart by a blank line, links by their text. */
    private fun plain(markdown: String): String {
        val document = ditto.commonmark.parser.Parser.builder().build().parse(markdown)
        val out = StringBuilder()
        document.accept(object : ditto.commonmark.node.AbstractVisitor() {
            private fun block(node: ditto.commonmark.node.Node) {
                if (out.isNotEmpty()) out.append("\n\n")
                visitChildren(node)
            }
            override fun visit(paragraph: ditto.commonmark.node.Paragraph) {
                if (paragraph.parent is ditto.commonmark.node.ListItem && paragraph.previous == null) visitChildren(paragraph) else block(paragraph)
            }
            override fun visit(heading: ditto.commonmark.node.Heading) = block(heading)
            override fun visit(listItem: ditto.commonmark.node.ListItem) {
                out.append(if (out.isEmpty()) "" else if (listItem.previous == null) "\n\n" else "\n").append("• ")
                visitChildren(listItem)
            }
            override fun visit(code: ditto.commonmark.node.FencedCodeBlock) { block(code); out.append(code.literal.trimEnd()) }
            override fun visit(code: ditto.commonmark.node.IndentedCodeBlock) { block(code); out.append(code.literal.trimEnd()) }
            override fun visit(text: ditto.commonmark.node.Text) { out.append(text.literal) }
            override fun visit(code: ditto.commonmark.node.Code) { out.append(code.literal) }
            override fun visit(softLineBreak: ditto.commonmark.node.SoftLineBreak) { out.append(' ') }
            override fun visit(hardLineBreak: ditto.commonmark.node.HardLineBreak) { out.append('\n') }
        })
        return out.toString().trim()
    }
}

/**
 * The schemas of the TOML files of the project at a root: where they come from ([SchemaSource], the project's cache)
 * and one registry reading them, made again once its schemas may have changed on the web ([SchemaSource.FRESH]).
 */
class TomlSchemas internal constructor(val source: SchemaSource) {
    private var registry = SchemaRegistry(load = source::get)
    private var made = wallClockMillis()

    /**
     * [tables]' schema problems, [file]'s schema found as Taplo finds it; none where it has no schema. May wait on the
     * web; holds no lock completion or hover take.
     */
    fun problems(syntax: TomlSyntax, tables: TomlTables, file: FilePath?): List<TomlError> {
        val uri = TomlSchema.of(syntax, tables, file, source) ?: return emptyList()
        return TomlSchema.problems(tables, registry(), uri)
    }

    /** A registry of the schemas read so far alone, for completion and hover on the interface's thread: it reaches no web. */
    private var kept: Pair<Int, SchemaRegistry>? = null

    private val keptLock = SynchronizedObject()
    private val registryLock = SynchronizedObject()

    private fun kept(): SchemaRegistry = synchronized(keptLock) {
        val reads = source.reads
        kept?.let { (at, registry) -> if (at == reads) return registry }
        SchemaRegistry(load = { source.get(it, fetch = false) }).also { kept = reads to it }
    }

    /** The schemas for [path] in [file]'s document from those read already; none where its schema is not read yet. */
    private fun schemasAt(syntax: TomlSyntax, tables: TomlTables, file: FilePath?, path: List<Any>): List<JsonObject> {
        val uri = TomlSchema.of(syntax, tables, file, source, fetch = false) ?: return emptyList()
        val registry = kept()
        return runCatching { registry.schemasAt(uri, TomlSchema.json(tables.root), path) }.getOrDefault(emptyList())
    }

    /**
     * Whether [file] may have a schema, as [TomlSchema.of] finds one, before [text] is parsed: its configuration's, the
     * catalog's for its name, or one the text may name; and its tree fits the memory checks take. A data file with no
     * schema is never parsed for completion or hover.
     */
    private fun mayHaveSchema(text: CharSequence, file: FilePath?): Boolean {
        // Too large to parse in the memory checks may take, as the checks themselves are skipped.
        if (!ditto.ide.code.CheckMemory.fits(text.length, ditto.ide.code.CheckMemory.TOML)) return false
        val config = file?.let { runCatching { tomlConfigSchema(it) }.getOrNull() }
        if (config?.off == true) return false
        return config?.uri != null || file?.let { source.forFile(it, fetch = false) } != null || TomlSchema.mayName(text)
    }

    /** What completes at [offset] of [text] by its schema ([TomlSchema.offers]); null where nothing does. Never reaches the web. */
    fun offers(text: CharSequence, offset: Int, file: FilePath?): TomlSchema.Offers? {
        if (!mayHaveSchema(text, file)) return null
        val syntax = TomlSyntax.read(text)
        val tables = TomlTables.of(syntax)
        return TomlSchema.offers(syntax, tables, offset) { path -> schemasAt(syntax, tables, file, path) }
    }

    /** The schema's text on the key at [offset] of [text]; null where none. Never reaches the web. */
    fun hover(text: CharSequence, offset: Int, file: FilePath?): String? {
        if (!mayHaveSchema(text, file)) return null
        val syntax = TomlSyntax.read(text)
        val path = TomlSchema.keyPathAt(syntax, offset) ?: return null
        return TomlSchema.hover(schemasAt(syntax, TomlTables.of(syntax), file, path))
    }

    /** The registry, made again once it is older than [SchemaSource.FRESH]. */
    fun registry(): SchemaRegistry = synchronized(registryLock) {
        if (wallClockMillis() - made > SchemaSource.FRESH.inWholeMilliseconds) {
            registry = SchemaRegistry(load = source::get)
            made = wallClockMillis()
        }
        return registry
    }

    companion object {
        private val byRoot = SharedMap<FilePath, TomlSchemas>()

        /** The cache of the project at [root]: `.<product id>/cache/schemas`. */
        private fun cacheOf(root: FilePath) = root.resolve(".${EditorSettings.productId}").resolve("cache").resolve("schemas")

        /** The schemas of the project at [root], kept for the run. */
        fun of(root: FilePath): TomlSchemas = byRoot.getOrPut(root) { TomlSchemas(SchemaSource(cacheOf(root))) }
    }
}
