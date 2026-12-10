package ditto.ide.schema

import ditto.ide.Disk
import ditto.ide.code.SharedMap
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import toolkit.files.FilePath
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.minutes

/**
 * Where schemas come from, as Taplo fetches them: the releases' meta-schemas, carried; a file's from disk; one on the
 * web fetched and kept in [cache] (the project's cache), read again from the web once it is older than [FRESH]
 * (Taplo's ten minutes), and read from [cache] where the web cannot be reached. Every call may block on the network:
 * never on the interface's thread. [web] reads a URL's text (tests give their own); null where it cannot.
 */
class SchemaSource(private val cache: FilePath?, private val web: (SchemaUri) -> String? = ::download) {
    /** A schema of SchemaStore's catalog: its name, where it is, and the file names it is for (`fileMatch`). */
    class Entry(val name: String, val description: String, val url: SchemaUri, val fileMatch: List<String>)

    private val read = SharedMap<SchemaUri, Kept>()

    /** A schema read (null where it could not be): when, from the web; its file's time, from disk. */
    private class Kept(val schema: JsonElement?, val at: Long)

    /** How many schemas have been read so far: what was read without [get]'s `fetch` may have changed once it grows. */
    val reads: Int get() = synchronized(lock) { count }
    private var count = 0
    private val lock = SynchronizedObject()

    /** The schema at [uri] (without fragment); null where it cannot be had. Without [fetch], only one already read. */
    fun get(uri: SchemaUri, fetch: Boolean = true): JsonElement? {
        SchemaRegistry.metaSchema(uri)?.let { return it }
        val old = read[uri]
        if (!fetch) return old?.schema
        when (uri.scheme) {
            "file" -> {
                // Read again whenever the file changed, as an editor's own schema file does as it is edited.
                val path = uri.filePath() ?: return null
                val modified = if (Disk.exists(path)) Disk.modified(path) else -1L
                if (old != null && old.at == modified) return old.schema
                val schema = if (modified < 0) null else runCatching { SchemaRegistry.parse(Disk.text(path) ?: return@runCatching null) }.getOrNull()
                return keep(uri, Kept(schema, modified), old)
            }
            "http", "https" -> {
                val now = wallClockMillis()
                if (old != null && now - old.at < (if (old.schema != null) FRESH else RETRY).inWholeMilliseconds) return old.schema
                // A refetch that fails keeps the copy read before; one never had is asked again after [RETRY].
                return keep(uri, Kept(fetched(uri) ?: old?.schema, now), old)
            }
            else -> return null
        }
    }

    private fun keep(uri: SchemaUri, kept: Kept, old: Kept?): JsonElement? {
        read[uri] = kept
        if (kept.schema != null && kept.schema !== old?.schema) synchronized(lock) { count++ }
        return kept.schema
    }

    /** SchemaStore's catalog's entries: the schemas Taplo knows files by, by their names. */
    fun catalog(fetch: Boolean = true): List<Entry> {
        val catalog = get(CATALOG, fetch) as? JsonObject ?: return emptyList()
        entries?.let { (of, list) -> if (of === catalog) return list }
        matched.clear()
        return entriesOf(catalog).also { entries = catalog to it }
    }

    /** The catalog's entries, with the catalog they were read from. */
    @Volatile
    private var entries: Pair<JsonObject, List<Entry>>? = null

    private fun entriesOf(catalog: JsonObject): List<Entry> =
        (catalog["schemas"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val o = entry as? JsonObject ?: return@mapNotNull null
            val url = o.string("url")?.let { runCatching { SchemaUri(it) }.getOrNull() } ?: return@mapNotNull null
            val matches = (o["fileMatch"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
            Entry(o.string("name").orEmpty(), o.string("description").orEmpty(), url, matches)
        }

    /** The catalog's schema for [file], by its `fileMatch` globs, each under any directory, as Taplo matches them. */
    fun forFile(file: FilePath, kind: String = ".toml", fetch: Boolean = true): Entry? {
        val path = file.text
        val entries = catalog(fetch)
        return matched.getOrPut(path + kind) {
            Matched(entries.firstOrNull { entry ->
                entry.fileMatch.any { pattern -> (pattern.endsWith(kind) || kind.isEmpty()) && glob(if (pattern.startsWith("**/")) pattern else "**/$pattern").matches(path) }
            })
        }.entry
    }

    /** The entry a file got, or none. */
    private class Matched(val entry: Entry?)

    /** Each file's entry, by its path and kind, for the catalog read last. */
    private val matched = SharedMap<String, Matched>()

    private val globs = SharedMap<String, Regex>()

    private fun glob(pattern: String) = globs.getOrPut(pattern) { globRegex(pattern) }

    /** [uri] from the web, kept in [cache]; the kept copy where the web cannot be reached. */
    private fun fetched(uri: SchemaUri): JsonElement? {
        val kept = cache?.resolve(name(uri))
        if (kept != null && isFile(kept) && wallClockMillis() - Disk.modified(kept) < FRESH.inWholeMilliseconds) {
            runCatching { return SchemaRegistry.parse(Disk.text(kept) ?: error("not read")) }
        }
        val text = web(uri)
        val parsed = text?.let { runCatching { SchemaRegistry.parse(it) }.getOrNull() }
        if (parsed != null && kept != null) runCatching {
            kept.parent?.let(Disk::makeDirectories)
            Disk.write(kept, text)
        }
        return parsed ?: kept?.takeIf(::isFile)?.let { runCatching { SchemaRegistry.parse(Disk.text(it) ?: error("not read")) }.getOrNull() }
    }

    private fun isFile(path: FilePath): Boolean = Disk.exists(path) && !Disk.isDirectory(path)

    private fun name(uri: SchemaUri): String = sha256Hex(uri.toString().encodeToByteArray()).take(32) + ".json"

    companion object {
        /** SchemaStore's catalog, Taplo's default (`DEFAULT_CATALOGS`). */
        val CATALOG: SchemaUri = SchemaUri("https://www.schemastore.org/api/json/catalog.json")

        /** How long a schema read from the web is used before it is read again: Taplo's `DEFAULT_CACHE_EXPIRATION_TIME`. */
        val FRESH: kotlin.time.Duration = 10.minutes

        /** How long a schema that could not be had is not asked for again. */
        val RETRY: kotlin.time.Duration = 1.minutes

        /** [uri]'s text from the web; null where it cannot be had (offline, not found). */
        fun download(uri: SchemaUri): String? = downloadText(uri.toString())
    }
}
