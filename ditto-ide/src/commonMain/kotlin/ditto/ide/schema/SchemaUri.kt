package ditto.ide.schema

import toolkit.files.FilePath

/**
 * A URI as the JSON schemas name each other by (`$id`, `$ref`, `$schema`, the catalog's `url`), read and resolved as
 * Java's `java.net.URI` does (RFC 2396 with RFC 3986's `?` and `#` and Java's resolution): a text that is no URI is
 * refused with an [IllegalArgumentException], as Java's is with its `URISyntaxException`. Equal where the scheme and the
 * host differ only in case and the escapes only in the case of their hexadecimal digits.
 */
class SchemaUri private constructor(
    /** The scheme, as written; null for a relative reference. */
    val scheme: String?,
    // An opaque URI (a scheme, then something that does not start with `/`: `urn:x`) is its scheme-specific part alone.
    private val opaque: String?,
    private val authority: String?,
    private val path: String,
    private val query: String?,
    /** The fragment as written, escapes and all; null where there is none. */
    val rawFragment: String?,
    // What follows the scheme as the parsed text wrote it (`//host/a`, `///C:/a`, `x`), kept where the URI was read from
    // a text or only had its fragment changed, as Java's URI keeps its string; null where it was made by resolving.
    private val written: String? = null,
) {
    /** Whether it has a scheme. */
    val isAbsolute: Boolean get() = scheme != null

    /** Whether it has a scheme and what follows is not a path from the root: `urn:x`, `mailto:a@b`. */
    val isOpaque: Boolean get() = opaque != null

    /** What follows the scheme and ends at the fragment, as written. */
    val rawSchemeSpecificPart: String
        get() = written ?: opaque ?: buildString {
            authority?.let { append("//").append(it) }
            append(path)
            query?.let { append('?').append(it) }
        }

    /** [rawSchemeSpecificPart] with its escapes read. */
    val schemeSpecificPart: String get() = unescaped(rawSchemeSpecificPart)

    /** The fragment with its escapes read. */
    val fragment: String? get() = rawFragment?.let(::unescaped)

    /** The URI without its fragment. */
    fun withoutFragment(): SchemaUri = SchemaUri(scheme, opaque, authority, path, query, null, written)

    /** The URI with the fragment [raw] (as written, escapes and all) in place of its own; none for null. */
    fun withFragment(raw: String?): SchemaUri = SchemaUri(scheme, opaque, authority, path, query, raw, written)

    /**
     * [other] read from this URI, as Java's `URI.resolve` does: itself where it is absolute or this is opaque, this URI
     * with its fragment alone changed where it is only a fragment, else this one's directory with its path put in,
     * `.` and `..` taken out.
     */
    fun resolve(other: SchemaUri): SchemaUri {
        if (other.isOpaque || isOpaque) return other
        if (other.scheme == null && other.authority == null && other.path.isEmpty() && other.rawFragment != null && other.query == null) {
            return if (rawFragment != null && other.rawFragment == rawFragment) this else SchemaUri(scheme, null, authority, path, query, other.rawFragment)
        }
        if (other.scheme != null) return other
        if (other.authority != null) return SchemaUri(scheme, null, other.authority, other.path, other.query, other.rawFragment)
        val resolved = if (other.path.startsWith("/")) other.path else normalized(path.substring(0, path.lastIndexOf('/') + 1) + other.path)
        return SchemaUri(scheme, null, authority, resolved, other.query, other.rawFragment)
    }

    override fun toString(): String = buildString {
        scheme?.let { append(it).append(':') }
        append(rawSchemeSpecificPart)
        rawFragment?.let { append('#').append(it) }
    }

    // What equality reads: the scheme and host in lower case, the escapes' digits in upper case.
    private val key: String by lazy {
        buildString {
            scheme?.let { append(it.lowercase()).append(':') }
            if (opaque != null) append(escapesUpper(opaque))
            else {
                authority?.let { append("//").append(escapesUpper(it.lowercase())) }
                append(escapesUpper(path))
                query?.let { append('?').append(escapesUpper(it)) }
            }
            rawFragment?.let { append('#').append(escapesUpper(it)) }
        }
    }

    override fun equals(other: Any?): Boolean = other is SchemaUri && other.key == key

    override fun hashCode(): Int = key.hashCode()

    companion object {
        /**
         * [text] as a URI; throws [IllegalArgumentException] where it is none: a character a URI may not hold (a space,
         * `"<>\^`{|}`, a control character, `[` or `]` outside an IPv6 host), a `%` without two hexadecimal digits, a
         * scheme that does not start with a letter, an opaque URI with nothing after its scheme, an unfinished host.
         */
        operator fun invoke(text: String): SchemaUri {
            for ((i, c) in text.withIndex()) {
                val legal = when {
                    c == '%' -> i + 2 < text.length && text[i + 1].isHex() && text[i + 2].isHex()
                    c.code < 0x80 -> c.isAsciiLetter() || c in '0'..'9' || c in LEGAL
                    else -> !c.isISOControl() && !isSpaceChar(c)
                }
                require(legal) { "Illegal character in URI at index $i: $text" }
            }
            var rest = text
            var fragment: String? = null
            rest.indexOf('#').let { at ->
                if (at >= 0) {
                    fragment = rest.substring(at + 1)
                    rest = rest.substring(0, at)
                }
            }
            require(fragment == null || '#' !in fragment.orEmpty()) { "Illegal character in fragment: $text" }
            // The scheme: letters, digits, `+`, `-` and `.` after a letter, before a `:` that comes before any `/`, `?`.
            var scheme: String? = null
            val colon = rest.indexOf(':')
            if (colon >= 0 && rest.indexOfAny(charArrayOf('/', '?')).let { it < 0 || it > colon }) {
                require(colon > 0) { "Expected scheme name at index 0: $text" }
                val name = rest.substring(0, colon)
                require(name[0].isAsciiLetter() && name.all { it.isAsciiLetter() || it in '0'..'9' || it in "+-." }) { "Illegal character in scheme name: $text" }
                scheme = name
                rest = rest.substring(colon + 1)
                require(rest.isNotEmpty()) { "Expected scheme-specific part at index ${colon + 1}: $text" }
            }
            require('[' !in rest.substringBefore('?').removePrefix("//").substringBefore('/') || rest.startsWith("//")) { "Illegal character in URI: $text" }
            if (scheme != null && !rest.startsWith("/")) {
                require('[' !in rest && ']' !in rest) { "Illegal character in scheme-specific part: $text" }
                return SchemaUri(scheme, rest, null, "", null, fragment, rest)
            }
            var query: String? = null
            rest.indexOf('?').let { at ->
                if (at >= 0) {
                    query = rest.substring(at + 1)
                    rest = rest.substring(0, at)
                }
            }
            val written = (if (query != null) "$rest?$query" else rest)
            var authority: String? = null
            if (rest.startsWith("//")) {
                val end = rest.indexOf('/', 2).let { if (it < 0) rest.length else it }
                authority = rest.substring(2, end)
                rest = rest.substring(end)
                // An empty authority is none (`file:///a`), but `http://` with nothing after it names nothing.
                require(authority.isNotEmpty() || rest.isNotEmpty() || query != null) { "Expected authority: $text" }
                checkHost(authority, text)
                if (authority.isEmpty()) authority = null
            }
            require('[' !in rest && ']' !in rest && '[' !in (query ?: "") && ']' !in (query ?: "") && '[' !in (fragment ?: "") && ']' !in (fragment ?: "")) { "Illegal character in URI: $text" }
            // A relative reference's first segment holds no `:`, which would read as its scheme.
            require(scheme != null || authority != null || ':' !in rest.substringBefore('/')) { "Illegal character in path: $text" }
            return SchemaUri(scheme, null, authority, rest, query, fragment, written)
        }

        // A host in `[...]` is an IPv6 (or IPvFuture) address; an authority with an unclosed `[` is no URI.
        private fun checkHost(authority: String, text: String) {
            val at = authority.indexOf('[')
            if (at < 0) return
            val close = authority.indexOf(']', at)
            require(close > at + 1 && authority.substring(at + 1, close).all { it.isHex() || it == ':' || it == '.' }) { "Malformed IPv6 address: $text" }
        }

        /** [text] with its percent escapes read as UTF-8 bytes. */
        private fun unescaped(text: String): String = if ('%' !in text) text else percentDecode(text)

        private fun escapesUpper(text: String): String {
            if ('%' !in text) return text
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                out.append(text[i])
                if (text[i] == '%' && i + 2 < text.length) {
                    out.append(text[i + 1].uppercaseChar()).append(text[i + 2].uppercaseChar())
                    i += 2
                }
                i++
            }
            return out.toString()
        }

        private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

        // What a URI's characters may be, besides letters and digits: Java's unreserved and reserved marks (not `[` and `]`, which only an IPv6 host holds).
        private const val LEGAL = "-_.!~*'();/?:@&=+$,#[]"

        /** [path] with `.` segments taken out, `..` segments taken out with the segment before them where there is one, doubled slashes made one. */
        private fun normalized(path: String): String {
            val absolute = path.startsWith("/")
            val kept = ArrayList<String>()
            val names = path.split('/')
            var ends = false
            for ((i, name) in names.withIndex()) {
                val last = i == names.lastIndex
                when {
                    name.isEmpty() -> if (last && kept.isNotEmpty()) ends = true
                    name == "." -> if (last) ends = true
                    name == ".." -> {
                        if (kept.isNotEmpty() && kept.last() != "..") kept.removeAt(kept.lastIndex) else kept += name
                        if (last) ends = true
                    }
                    else -> kept += name
                }
            }
            val joined = kept.joinToString("/")
            return (if (absolute) "/" else "") + joined + if (ends && joined.isNotEmpty()) "/" else ""
        }
    }
}

/**
 * [text] with each `%xx` read as a byte of UTF-8 text, as Java's `URLDecoder` reads it where `+` is first made `%2B`
 * (so a `+` stays); throws [IllegalArgumentException] for a `%` without two hexadecimal digits.
 */
internal fun percentDecode(text: String): String {
    if ('%' !in text) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        if (text[i] != '%') {
            out.append(text[i++])
            continue
        }
        // A run of escapes is one text: its bytes decoded together, so a character of several bytes comes out whole.
        val bytes = ArrayList<Byte>()
        while (i < text.length && text[i] == '%') {
            require(i + 2 < text.length) { "Incomplete trailing escape (%) pattern" }
            val value = text.substring(i + 1, i + 3).takeIf { pair -> pair.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } }?.toInt(16)
            requireNotNull(value) { "Illegal hex characters in escape (%) pattern" }
            bytes += value.toByte()
            i += 3
        }
        out.append(bytes.toByteArray().decodeToString())
    }
    return out.toString()
}

/** Whether [c] is a space separator, a line separator or a paragraph separator (Java's `Character.isSpaceChar`). */
internal fun isSpaceChar(c: Char): Boolean = when (c.category) {
    CharCategory.SPACE_SEPARATOR, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR -> true
    else -> false
}

/** The file a `file:` URI names; null for any other URI. */
internal fun SchemaUri.filePath(): FilePath? {
    if (scheme?.lowercase() != "file" || isOpaque) return null
    val path = schemeSpecificPart.removePrefix("//").let { if (it.startsWith("/")) it else it.substringAfter('/', "") .let { rest -> "/$rest" } }
    // A Windows drive's path is written `/C:/dir`.
    return FilePath.of(if (path.length >= 3 && path[0] == '/' && path[2] == ':') path.substring(1) else path)
}

/** The `file:` URI of [path], absolute: `file:///dir/name`, `file:///C:/dir/name`. */
internal fun fileUri(path: FilePath): SchemaUri {
    val text = path.text
    return SchemaUri("file://" + (if (text.startsWith("/")) text else "/$text").let { SchemaRegistry.encoded(it) })
}
