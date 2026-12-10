package ditto.ide.schema

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Where schemas come from, as Taplo fetches them: the releases' meta-schemas, carried; a file's from disk; one on the
 * web fetched and kept in [cache] (the project's cache), read again from the web once it is older than [FRESH]
 * (Taplo's ten minutes), and read from [cache] where the web cannot be reached. Every call may block on the network:
 * never on the interface's thread. [web] reads a URL's text (tests give their own); null where it cannot.
 */
class SchemaSource(private val cache: Path?, private val web: (URI) -> String? = ::download) {
    /** A schema of SchemaStore's catalog: its name, where it is, and the file names it is for (`fileMatch`). */
    class Entry(val name: String, val description: String, val url: URI, val fileMatch: List<String>)

    private val read = ConcurrentHashMap<URI, Kept>()

    /** A schema read (null where it could not be): when, from the web; its file's time, from disk. */
    private class Kept(val schema: JsonElement?, val at: Long)

    /** How many schemas have been read so far: what was read without [get]'s `fetch` may have changed once it grows. */
    val reads: Int get() = count.get()
    private val count = java.util.concurrent.atomic.AtomicInteger()

    /** The schema at [uri] (without fragment); null where it cannot be had. Without [fetch], only one already read. */
    fun get(uri: URI, fetch: Boolean = true): JsonElement? {
        SchemaRegistry.metaSchema(uri)?.let { return it }
        val old = read[uri]
        if (!fetch) return old?.schema
        when (uri.scheme) {
            "file" -> {
                // Read again whenever the file changed, as an editor's own schema file does as it is edited.
                val path = runCatching { Path.of(uri) }.getOrNull() ?: return null
                val modified = runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrDefault(-1L)
                if (old != null && old.at == modified) return old.schema
                val schema = if (modified < 0) null else runCatching { SchemaRegistry.parse(Files.readString(path)) }.getOrNull()
                return keep(uri, Kept(schema, modified), old)
            }
            "http", "https" -> {
                val now = System.currentTimeMillis()
                if (old != null && now - old.at < (if (old.schema != null) FRESH else RETRY).toMillis()) return old.schema
                // A refetch that fails keeps the copy read before; one never had is asked again after [RETRY].
                return keep(uri, Kept(fetched(uri) ?: old?.schema, now), old)
            }
            else -> return null
        }
    }

    private fun keep(uri: URI, kept: Kept, old: Kept?): JsonElement? {
        read[uri] = kept
        if (kept.schema != null && kept.schema !== old?.schema) count.incrementAndGet()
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
    @Volatile private var entries: Pair<JsonObject, List<Entry>>? = null

    private fun entriesOf(catalog: JsonObject): List<Entry> =
        (catalog["schemas"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val o = entry as? JsonObject ?: return@mapNotNull null
            val url = o.string("url")?.let { runCatching { URI(it) }.getOrNull() } ?: return@mapNotNull null
            val matches = (o["fileMatch"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
            Entry(o.string("name").orEmpty(), o.string("description").orEmpty(), url, matches)
        }

    /** The catalog's schema for [file], by its `fileMatch` globs, each under any directory, as Taplo matches them. */
    fun forFile(file: Path, kind: String = ".toml", fetch: Boolean = true): Entry? {
        val path = file.toAbsolutePath().normalize().toString().replace('\\', '/')
        val entries = catalog(fetch)
        return matched.getOrPut(path + kind) {
            Optional.ofNullable(entries.firstOrNull { entry ->
                entry.fileMatch.any { pattern -> (pattern.endsWith(kind) || kind.isEmpty()) && glob(if (pattern.startsWith("**/")) pattern else "**/$pattern").matches(Path.of(path)) }
            })
        }.orElse(null)
    }

    /** Each file's entry, by its path and kind, for the catalog read last. */
    private val matched = ConcurrentHashMap<String, Optional<Entry>>()

    private val globs = ConcurrentHashMap<String, java.nio.file.PathMatcher>()

    private fun glob(pattern: String) = globs.getOrPut(pattern) { FileSystems.getDefault().getPathMatcher("glob:$pattern") }

    /** [uri] from the web, kept in [cache]; the kept copy where the web cannot be reached. */
    private fun fetched(uri: URI): JsonElement? {
        val kept = cache?.resolve(name(uri))
        if (kept != null && Files.isRegularFile(kept) && System.currentTimeMillis() - Files.getLastModifiedTime(kept).toMillis() < FRESH.toMillis()) {
            runCatching { return SchemaRegistry.parse(Files.readString(kept)) }
        }
        val text = web(uri)
        val parsed = text?.let { runCatching { SchemaRegistry.parse(it) }.getOrNull() }
        if (parsed != null && kept != null) runCatching {
            Files.createDirectories(kept.parent)
            Files.writeString(kept, text)
        }
        return parsed ?: kept?.takeIf { Files.isRegularFile(it) }?.let { runCatching { SchemaRegistry.parse(Files.readString(it)) }.getOrNull() }
    }

    private fun name(uri: URI): String =
        MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray()).joinToString("") { "%02x".format(it) }.take(32) + ".json"

    companion object {
        /** SchemaStore's catalog, Taplo's default (`DEFAULT_CATALOGS`). */
        val CATALOG: URI = URI("https://www.schemastore.org/api/json/catalog.json")

        /** How long a schema read from the web is used before it is read again: Taplo's `DEFAULT_CACHE_EXPIRATION_TIME`. */
        val FRESH: Duration = Duration.ofMinutes(10)

        /** How long a schema that could not be had is not asked for again. */
        val RETRY: Duration = Duration.ofMinutes(1)

        private val TIMEOUT: Duration = Duration.ofSeconds(10)

        /** [uri]'s text from the web; null where it cannot be had (offline, not found). */
        fun download(uri: URI): String? = runCatching {
            val response = http.send(HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build(), HttpResponse.BodyHandlers.ofString())
            response.body().takeIf { response.statusCode() == 200 }
        }.getOrNull()

        private val http: HttpClient by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(TIMEOUT).build() }

        /** The cache of the project at [root]: `.<product id>/cache/schemas`. */
        fun cacheOf(root: Path): Path = root.resolve(".${toolkit.files.Product.id}").resolve("cache").resolve("schemas")
    }
}
