// Ported from yaml 2.9.0 (src/compose/*, src/doc/directives.ts, src/schema/**), ISC licence,
// Copyright Eemeli Aro <eemeli@gmail.com>. Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml.format

import ditto.ide.code.appendCodePointOf
import ditto.ide.code.hex
import ditto.ide.yaml.isStackOverflow
import ditto.ide.yaml.nestingLimit
import kotlin.math.pow

/** A composed node: yaml's Scalar, Alias, YAMLMap or YAMLSeq. */
/** What a collection holds: a node, or a key and value. */
internal sealed interface YItem

internal sealed class YNode : YItem {
    var range = IntArray(3)
    var srcToken: CstToken? = null
    var anchor: String? = null
    var tag: String? = null
    var comment = ""
    var commentBefore = ""
}

/** How a scalar is written. */
internal enum class ScalarType { PLAIN, QUOTE_SINGLE, QUOTE_DOUBLE, BLOCK_FOLDED, BLOCK_LITERAL }

internal class YScalar(var value: Any?) : YNode() {
    var type: ScalarType? = null
    var source = ""
}

internal class YAlias(val source: String) : YNode()

/** A map or sequence. Map items are [YPair]s; sequence items are nodes, or pairs after `!!pairs` or `!!omap`. */
internal class YCollection(val isMap: Boolean) : YNode() {
    val items = ArrayList<YItem>()
    var flow = false
}

internal class YPair(var key: YNode, var value: YNode? = null) : YItem {
    var srcToken: CstItem? = null
}

/** A composed document, and the problems yaml found in it. */
internal class YDocument(val contents: YNode?, val range: IntArray) {
    val errors = ArrayList<YamlProblem>()
    val warnings = ArrayList<YamlProblem>()
}

/** A problem yaml reports: the text from [start] to [end] (yaml's `pos`), what it says, and whether it is only a warning. */
internal class YamlProblem(val start: Int, val end: Int, val message: String, val warning: Boolean)

/**
 * What yaml's Composer is given. The defaults are what yaml-unist-parser passes (Prettier's): `strict`, no `uniqueKeys`, merge
 * keys, and the composer throws the first error. yaml-language-server passes `strict: false`, yaml's default `uniqueKeys`, no
 * `merge` and its `!include` tag, and reads every error and warning ([collect]). It runs on Node, where [buffer] is set and `!!binary`
 * is read by `Buffer.from`, which takes any text; without it (Prettier's bundle) yaml reads it with `atob`, which throws on a bad one.
 */
internal class YamlComposeOptions(
    val strict: Boolean = true,
    val uniqueKeys: Boolean = false,
    val merge: Boolean = true,
    val includeTag: Boolean = false,
    val collect: Boolean = false,
    val buffer: Boolean = false,
    val checkOnly: Boolean = false,
)

/** Thrown when the text is not valid YAML; [offset] is where yaml reports the first error. */
internal class YamlSyntaxError(val offset: Int, message: String) : Exception(message)

/** A JS value with identity only, such as a Symbol, Date or Uint8Array. */
private class Unique

/** JS `undefined`, which a scalar's value is where a tag's resolve returns nothing. */
private object Undefined

private const val YAML_TAG = "tag:yaml.org,2002:"

/** A tag yaml resolves nodes by; [default] is 0 for false, 1 for true, 2 for `'key'`. */
private sealed class TagDef(val tag: String, val default: Int)

/** A scalar's tag: the plain scalars it takes untagged ([test]), and the value it gives a scalar's text. */
private class ScalarTag(tag: String, default: Int = 1, val test: Regex? = null, val resolve: (String, (String) -> Unit) -> Any?) :
    TagDef(tag, default) {
    fun copy(default: Int, keepTest: Boolean) = ScalarTag(tag, default, if (keepTest) test else null, resolve)
}

/** A collection's tag: the collection it takes ([collection], "map" or "seq"), and the node it makes of one. */
private class CollectionTag(tag: String, val collection: String, default: Int = 1, val resolve: (YCollection, (String) -> Unit) -> YNode) :
    TagDef(tag, default) {
    fun copy(default: Int) = CollectionTag(tag, collection, default, resolve)
}

private class Schema(val tags: MutableList<TagDef>, val knownTags: Map<String, TagDef>) {
    val scalar get() = STR
}

private val STR = ScalarTag(YAML_TAG + "str", resolve = { s, _ -> s })
private val MAP = CollectionTag(YAML_TAG + "map", "map", resolve = { c, onError ->
    if (!c.isMap) onError("Expected a mapping for this tag")
    c
})
private val SEQ = CollectionTag(YAML_TAG + "seq", "seq", resolve = { c, onError ->
    if (c.isMap) onError("Expected a sequence for this tag")
    c
})
private val NULL = ScalarTag(YAML_TAG + "null", test = Regex("^(?:~|[Nn]ull|NULL)?$"), resolve = { _, _ -> null })
private val BOOL = ScalarTag(YAML_TAG + "bool", test = Regex("^(?:[Tt]rue|TRUE|[Ff]alse|FALSE)$"),
    resolve = { s, _ -> s[0] == 't' || s[0] == 'T' })
private val INT_OCT = ScalarTag(YAML_TAG + "int", test = Regex("^0o[0-7]+$"), resolve = { s, _ -> jsParseInt(s.substring(2), 8) })
private val INT = ScalarTag(YAML_TAG + "int", test = Regex("^[-+]?[0-9]+$"), resolve = { s, _ -> jsParseInt(s, 10) })
private val INT_HEX = ScalarTag(YAML_TAG + "int", test = Regex("^0x[0-9a-fA-F]+$"), resolve = { s, _ -> jsParseInt(s.substring(2), 16) })
private val FLOAT_NAN = ScalarTag(YAML_TAG + "float", test = Regex("^(?:[-+]?\\.(?:inf|Inf|INF)|\\.nan|\\.NaN|\\.NAN)$"),
    resolve = { s, _ ->
        if (s.takeLast(3).lowercase() == "nan") Double.NaN
        else if (s[0] == '-') Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
    })
private val FLOAT_EXP = ScalarTag(YAML_TAG + "float", test = Regex("^[-+]?(?:\\.[0-9]+|[0-9]+(?:\\.[0-9]*)?)[eE][-+]?[0-9]+$"),
    resolve = { s, _ -> jsParseFloat(s) })
private val FLOAT = ScalarTag(YAML_TAG + "float", test = Regex("^[-+]?(?:\\.[0-9]+|[0-9]+\\.[0-9]*)$"), resolve = { s, _ -> jsParseFloat(s) })
private val MERGE = ScalarTag(YAML_TAG + "merge", default = 2, test = Regex("^<<$"), resolve = { _, _ -> Unique() })
private val BINARY = ScalarTag(YAML_TAG + "binary", default = 0, resolve = { s, _ ->
    atobCheck(s.replace("\n", "").replace("\r", ""))
    Unique()
})

/** yaml-language-server's `!include` scalar tag (parser/custom-tag-provider.ts, IncludeTag). */
private val INCLUDE = ScalarTag("!include", default = 0, resolve = { s, onError ->
    if (s.any { !isJsWhitespace(it) }) s else {
        onError("!include without value")
        Undefined
    }
})
private val BINARY_BUFFER = ScalarTag(YAML_TAG + "binary", default = 0, resolve = { _, _ -> Unique() })
private val TIMESTAMP_TEST = Regex(
    "^([0-9]{4})-([0-9]{1,2})-([0-9]{1,2})(?:(?:t|T|[ \\t]+)([0-9]{1,2}):([0-9]{1,2}):([0-9]{1,2}(\\.[0-9]+)?)" +
        "(?:[ \\t]*(Z|[-+][012]?[0-9](?::[0-9]{2})?))?)?$",
)
private val TIMESTAMP = ScalarTag(YAML_TAG + "timestamp", test = TIMESTAMP_TEST, resolve = { s, _ ->
    if (!TIMESTAMP_TEST.matches(s)) throw IllegalArgumentException("!!timestamp expects a date, starting with yyyy-mm-dd")
    Unique()
})
private val OMAP = CollectionTag(YAML_TAG + "omap", "seq", default = 0, resolve = { c, onError ->
    resolvePairs(c, onError)
    val seen = ArrayList<Any?>()
    for (item in c.items) {
        val key = (item as? YPair)?.key
        if (key is YScalar) {
            if (seen.any { sameValueZero(it, key.value) }) onError("Ordered maps must not include duplicate keys: ${key.value}")
            else seen.add(key.value)
        }
    }
    c
})
private val PAIRS = CollectionTag(YAML_TAG + "pairs", "seq", default = 0, resolve = { c, onError -> resolvePairs(c, onError) })
private val SET = CollectionTag(YAML_TAG + "set", "map", default = 0, resolve = { c, onError ->
    if (c.isMap) {
        if (!c.hasAllNullValues()) onError("Set items must all have null values")
    } else {
        onError("Expected a mapping for this tag")
    }
    c
})

private fun yaml11Int(test: String, offset: Int, radix: Int) = ScalarTag(YAML_TAG + "int", test = Regex(test), resolve = { s, _ ->
    val sign = s[0]
    val n = jsParseInt(s.substring(if (sign == '-' || sign == '+') offset + 1 else offset).replace("_", ""), radix)
    if (sign == '-') -1 * n else n
})

private fun parseSexagesimal(s: String): Double {
    val sign = s[0]
    val parts = if (sign == '-' || sign == '+') s.substring(1) else s
    val res = parts.replace("_", "").split(':').fold(0.0) { acc, p -> acc * 60 + jsNumber(p) }
    return if (sign == '-') -1 * res else res
}

private val CORE_TAGS = listOf(MAP, SEQ, STR, NULL, BOOL, INT_OCT, INT, INT_HEX, FLOAT_NAN, FLOAT_EXP, FLOAT, MERGE)
private val CORE_KNOWN_TAGS = listOf(BINARY, MERGE, OMAP, PAIRS, SET, TIMESTAMP).associateBy { it.tag }
private val YAML11_TAGS = listOf(
    MAP, SEQ, STR, NULL,
    ScalarTag(YAML_TAG + "bool", test = Regex("^(?:Y|y|[Yy]es|YES|[Tt]rue|TRUE|[Oo]n|ON)$"), resolve = { _, _ -> true }),
    ScalarTag(YAML_TAG + "bool", test = Regex("^(?:N|n|[Nn]o|NO|[Ff]alse|FALSE|[Oo]ff|OFF)$"), resolve = { _, _ -> false }),
    yaml11Int("^[-+]?0b[0-1_]+$", 2, 2),
    yaml11Int("^[-+]?0[0-7_]+$", 1, 8),
    yaml11Int("^[-+]?[0-9][0-9_]*$", 0, 10),
    yaml11Int("^[-+]?0x[0-9a-fA-F_]+$", 2, 16),
    FLOAT_NAN,
    ScalarTag(YAML_TAG + "float", test = Regex("^[-+]?(?:[0-9][0-9_]*)?(?:\\.[0-9_]*)?[eE][-+]?[0-9]+$"),
        resolve = { s, _ -> jsParseFloat(s.replace("_", "")) }),
    ScalarTag(YAML_TAG + "float", test = Regex("^[-+]?(?:[0-9][0-9_]*)?\\.[0-9_]*$"), resolve = { s, _ -> jsParseFloat(s.replace("_", "")) }),
    BINARY, MERGE, OMAP, PAIRS, SET,
    ScalarTag(YAML_TAG + "int", test = Regex("^[-+]?[0-9][0-9_]*(?::[0-5]?[0-9])+$"), resolve = { s, _ -> parseSexagesimal(s) }),
    ScalarTag(YAML_TAG + "float", test = Regex("^[-+]?[0-9][0-9_]*(?::[0-5]?[0-9])+\\.[0-9_]*$"), resolve = { s, _ -> parseSexagesimal(s) }),
    TIMESTAMP,
)

private fun resolvePairs(c: YCollection, onError: (String) -> Unit): YCollection {
    if (!c.isMap) {
        for (i in c.items.indices) {
            var item = c.items[i]
            if (item is YPair) continue
            if (item is YCollection && item.isMap) {
                if (item.items.size > 1) onError("Each pair must have its own sequence indicator")
                val pair = item.items.firstOrNull() as? YPair ?: YPair(YScalar(null))
                if (item.commentBefore.isNotEmpty()) {
                    val key = pair.key
                    key.commentBefore = if (key.commentBefore.isNotEmpty()) "${item.commentBefore}\n${key.commentBefore}" else item.commentBefore
                }
                if (item.comment.isNotEmpty()) {
                    val cn = pair.value ?: pair.key
                    cn.comment = if (cn.comment.isNotEmpty()) "${item.comment}\n${cn.comment}" else item.comment
                }
                item = pair
            }
            c.items[i] = when (item) {
                is YPair -> item
                is YNode -> YPair(item)
            }
        }
    } else {
        onError("Expected a sequence for this tag")
    }
    return c
}

private fun YCollection.hasAllNullValues() = items.all { item ->
    if (item !is YPair) return@all false
    val n = item.value
    n == null || (n is YScalar && n.value == null && n.commentBefore.isEmpty() && n.comment.isEmpty() && n.tag.isNullOrEmpty())
}

/** JS `===` over the values yaml resolves scalars to. */
private fun strictEquals(a: Any?, b: Any?): Boolean = when {
    a is Double && b is Double -> a.toDouble() == b.toDouble()
    a is Unique || b is Unique -> a === b
    else -> a == b
}

/** JS SameValueZero over the values yaml resolves scalars to. */
private fun sameValueZero(a: Any?, b: Any?): Boolean = when {
    a is Double && b is Double -> a == b || (a.isNaN() && b.isNaN())
    a is Unique || b is Unique -> a === b
    else -> a == b
}

/** JS parseInt over a string that holds only an optional sign and digits of [radix]. */
private fun jsParseInt(s: String, radix: Int): Double {
    var i = 0
    var negative = false
    if (i < s.length && (s[i] == '+' || s[i] == '-')) negative = s[i++] == '-'
    val start = i
    while (i < s.length && s[i].digitToIntOrNull(radix) != null) i++
    if (i == start) return Double.NaN
    val n = digitsToDouble(s.substring(start, i), radix)
    return if (negative) -n else n
}

/**
 * The number [digits] (all of [radix]) name, rounded to the nearest double, ties to even. Radix 10 is the text's own
 * conversion; the others read as a power of two (2, 4, 8, 16, 32), whose bits are exact.
 */
private fun digitsToDouble(digits: String, radix: Int): Double {
    if (radix == 10) return digits.toDouble()
    require(radix and (radix - 1) == 0) { "radix $radix is not a power of two" }
    val width = radix.countTrailingZeroBits()
    val bits = BooleanArray(digits.length * width)
    for ((n, c) in digits.withIndex()) {
        val digit = c.digitToInt(radix)
        for (b in 0 until width) bits[n * width + b] = (digit shr (width - 1 - b)) and 1 == 1
    }
    val first = bits.indexOf(true)
    if (first < 0) return 0.0
    val length = bits.size - first
    var mantissa = 0L
    for (b in first until first + minOf(length, 53)) mantissa = (mantissa shl 1) or (if (bits[b]) 1L else 0L)
    if (length <= 53) return mantissa.toDouble()
    val roundBit = bits[first + 53]
    var sticky = false
    for (b in first + 54 until bits.size) if (bits[b]) { sticky = true; break }
    if (roundBit && (sticky || mantissa and 1L == 1L)) mantissa++
    return mantissa.toDouble() * 2.0.pow(length - 53)
}

private val FLOAT_PREFIX = Regex("^[+-]?(?:Infinity|[0-9]+(?:\\.[0-9]*)?(?:[eE][+-]?[0-9]+)?|\\.[0-9]+(?:[eE][+-]?[0-9]+)?)")

/** JS parseFloat. */
private fun jsParseFloat(s: String): Double {
    val m = FLOAT_PREFIX.find(s.trimStart { isJsWhitespace(it) })?.value ?: return Double.NaN
    return when (m.trimStart('+', '-')) {
        "Infinity" -> if (m[0] == '-') Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        else -> m.toDouble()
    }
}

/** JS Number over the digit strings of a sexagesimal part. */
private fun jsNumber(s: String) = if (s.isEmpty()) 0.0 else s.toDoubleOrNull() ?: Double.NaN

/** Throws where JS atob() would, after yaml has removed line breaks. */
private fun atobCheck(input: String) {
    var s = input.filter { it != '\t' && it != '\n' && it != '\u000C' && it != '\r' && it != ' ' }
    if (s.length % 4 == 0) s = s.removeSuffix("=").removeSuffix("=")
    if (s.length % 4 == 1 || s.any { !(it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/') }) {
        throw IllegalArgumentException("The string to be decoded is not correctly encoded.")
    }
}

internal fun isJsWhitespace(c: Char) = when (c) {
    '\t', '\n', '\u000B', '\u000C', '\r', ' ', '\u00A0', '\u1680', '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF' -> true
    else -> c in '\u2000'..'\u200A'
}

/** JS decodeURIComponent; throws where it throws a URIError. */
private fun decodeUriComponent(s: String): String {
    if ('%' !in s) return s
    fun malformed(): Nothing = throw IllegalArgumentException("URIError: URI malformed")
    fun byteAt(i: Int): Int {
        if (i + 2 >= s.length || s[i] != '%') malformed()
        val h = (s[i + 1].digitToIntOrNull(16) ?: -1)
        val l = (s[i + 2].digitToIntOrNull(16) ?: -1)
        if (h < 0 || l < 0) malformed()
        return h * 16 + l
    }
    val out = StringBuilder()
    var i = 0
    while (i < s.length) {
        if (s[i] != '%') {
            out.append(s[i++])
            continue
        }
        val b = byteAt(i)
        i += 3
        if (b < 0x80) {
            out.append(b.toChar())
            continue
        }
        val n = when {
            b and 0xE0 == 0xC0 -> 1
            b and 0xF0 == 0xE0 -> 2
            b and 0xF8 == 0xF0 -> 3
            else -> malformed()
        }
        var cp = b and (0x3F shr n)
        repeat(n) {
            val cb = byteAt(i)
            if (cb and 0xC0 != 0x80) malformed()
            cp = (cp shl 6) or (cb and 0x3F)
            i += 3
        }
        if (cp < intArrayOf(0, 0x80, 0x800, 0x10000)[n] || cp > 0x10FFFF || cp in 0xD800..0xDFFF) malformed()
        out.appendCodePointOf(cp)
    }
    return out.toString()
}

private class Directives(var version: String = "1.2", var explicit: Boolean = false, tags: Map<String, String> = DEFAULT_TAGS) {
    var tags = LinkedHashMap(tags)
    var docStart = false
    private var atNextDocument = false

    fun atDocument(): Directives {
        val res = Directives(version, explicit, tags)
        when (version) {
            "1.1" -> atNextDocument = true
            "1.2" -> {
                atNextDocument = false
                explicit = false
                version = "1.2"
                tags = LinkedHashMap(DEFAULT_TAGS)
            }
        }
        return res
    }

    /** Adds a directive line; [onError] takes an offset in it, a message and whether it is only a warning. */
    fun add(line: String, onError: (Int, String, Boolean) -> Unit) {
        if (atNextDocument) {
            explicit = false
            version = "1.1"
            tags = LinkedHashMap(DEFAULT_TAGS)
            atNextDocument = false
        }
        val parts = line.trim { isJsWhitespace(it) }.split(Regex("[ \t]+")).toMutableList()
        when (val name = parts.removeAt(0)) {
            "%TAG" -> {
                if (parts.size != 2) {
                    onError(0, "%TAG directive should contain exactly two parts", false)
                    if (parts.size < 2) return
                }
                tags[parts[0]] = parts[1]
            }
            "%YAML" -> {
                explicit = true
                if (parts.size != 1) {
                    onError(0, "%YAML directive should contain exactly one part", false)
                    return
                }
                val v = parts[0]
                if (v == "1.1" || v == "1.2") version = v
                else onError(6, "Unsupported YAML version $v", Regex("^\\d+\\.\\d+$").matches(v))
            }
            else -> onError(0, "Unknown directive $name", true)
        }
    }

    fun tagName(source: String, onError: (String) -> Unit): String? {
        if (source == "!") return "!"
        if (source[0] != '!') {
            onError("Not a valid tag: $source")
            return null
        }
        if (source.getOrNull(1) == '<') {
            val verbatim = if (source.length >= 3) source.substring(2, source.length - 1) else ""
            if (verbatim == "!" || verbatim == "!!") {
                onError("Verbatim tags aren't resolved, so $source is invalid.")
                return null
            }
            if (source.last() != '>') onError("Verbatim tags must end with a >")
            return verbatim
        }
        val bang = source.lastIndexOf('!')
        val handle = source.substring(0, bang + 1)
        val suffix = source.substring(bang + 1)
        if (suffix.isEmpty()) onError("The $source tag has no suffix")
        val prefix = tags[handle]
        if (!prefix.isNullOrEmpty()) {
            return try {
                prefix + decodeUriComponent(suffix)
            } catch (e: IllegalArgumentException) {
                onError(e.message ?: "URIError: URI malformed")
                null
            }
        }
        if (handle == "!") return source
        onError("Could not resolve tag: $source")
        return null
    }

    companion object {
        val DEFAULT_TAGS = mapOf("!" to "!", "!!" to YAML_TAG)
    }
}

private class Props(
    val comma: CstToken?,
    val found: CstToken?,
    val spaceBefore: Boolean,
    var comment: String,
    val hasNewline: Boolean,
    val anchor: CstToken?,
    val tag: CstToken?,
    val newlineAfterProp: CstToken?,
    val end: Int,
    val start: Int,
)

private class Ctx(val directives: Directives, val schema: Schema) {
    var atKey = false
    var atRoot = true
}

private class ScalarResult(val value: String, val type: ScalarType?, val comment: String, val range: IntArray)

/** What yaml's Composer says where a document nests deeper than the stack holds: JavaScript's RangeError. */
private const val STACK_EXCEEDED = "Maximum call stack size exceeded"

/** yaml's Composer, with keepSourceTokens, over [options] (yaml-unist-parser's by default). */
internal class YamlComposer(private val options: YamlComposeOptions = YamlComposeOptions()) {
    private val directives = Directives()
    private var atDirectives = false
    private var doc: YDocument? = null
    private val docs = ArrayList<YDocument>()
    private var firstError: YamlSyntaxError? = null

    // How many collections deep the node being composed is ([nestingLimit]).
    private var depth = 0

    // What yaml's Composer has found since the last document it gave one to.
    private val errors = ArrayList<YamlProblem>()
    private val warnings = ArrayList<YamlProblem>()

    /** The documents; each one holds its [YDocument.errors] and [YDocument.warnings], as yaml's do. Throws the first error unless [YamlComposeOptions.collect]. */
    fun compose(tokens: List<CstToken>, endOffset: Int): List<YDocument> {
        for (token in tokens) next(token)
        val d = doc
        if (d != null) {
            decorate(d)
            docs.add(d)
        } else {
            if (atDirectives) error(endOffset, "Missing directives-end indicator line")
            val empty = YDocument(null, intArrayOf(0, endOffset, endOffset))
            decorate(empty)
            docs.add(empty)
        }
        if (!options.collect) firstError?.let { throw it }
        return docs
    }

    /** Gives [doc] the problems found since the last one it was given. */
    private fun decorate(doc: YDocument) {
        doc.errors.addAll(errors)
        doc.warnings.addAll(warnings)
        errors.clear()
        warnings.clear()
    }

    private fun problem(start: Int, end: Int, message: String, warning: Boolean): YamlProblem {
        if (!warning && firstError == null) firstError = YamlSyntaxError(start, message)
        return YamlProblem(start, end, message, warning)
    }

    private fun report(start: Int, end: Int, message: String, warning: Boolean) {
        (if (warning) warnings else errors).add(problem(start, end, message, warning))
    }

    /** yaml's getErrorPos of a number: the character at [offset]. */
    private fun error(offset: Int, message: String, warning: Boolean = false) = report(offset, offset + 1, message, warning)

    /** yaml's getErrorPos of a token: its source, or one character where it has none (a document or a collection). */
    private fun error(token: CstToken, message: String, warning: Boolean = false) =
        report(token.offset, token.offset + if (token is DocumentToken || token is CollectionToken) 1 else token.source.length, message, warning)

    /** yaml's getErrorPos of a node's range: from its start to its value's end. */
    private fun error(range: IntArray, message: String) = report(range[0], range[1], message, false)

    /** Streams [text] through [YamlParser.parseStream], checking all problems without retaining the CST or AST. */
    fun composeProblems(text: CharSequence, flushAt: Int = 16): List<YamlProblem> {
        val parser = YamlParser(lines = null)
        parser.parseStream(
            text,
            flushAt = flushAt,
            onTop = ::next,
            onFlush = ::flushStack,
            onFinish = ::finishStreamed,
        )
        val d = doc
        if (d != null) {
            decorate(d)
            docs.add(d)
        } else {
            if (atDirectives) error(text.length, "Missing directives-end indicator line")
            val empty = YDocument(null, intArrayOf(0, text.length, text.length))
            decorate(empty)
            docs.add(empty)
        }
        val out = ArrayList<YamlProblem>()
        for (document in docs) {
            out.addAll(document.errors)
            out.addAll(document.warnings)
        }
        return out
    }

    private class StreamDoc(val ctx: Ctx, val document: YDocument, val dirs: Directives)

    private sealed class StreamColl(val ctx: Ctx, var offset: Int)

    private class StreamMap(ctx: Ctx, offset: Int, val keys: UniqueKeys?) : StreamColl(ctx, offset) {
        var commentEnd: Int? = null
    }

    private class StreamSeq(ctx: Ctx, offset: Int) : StreamColl(ctx, offset)

    private fun hasTag(tokens: List<CstToken>?): Boolean {
        if (tokens == null) return false
        for (t in tokens) if (t.type == CstType.TAG) return true
        return false
    }

    private fun flushStack(stack: List<CstToken>) {
        if (stack.size < 2) return
        val docToken = stack[0] as? DocumentToken ?: return
        if (stack.size - 1 >= nestingLimit) return
        // Verify every open collection on the stack is an untagged block map/seq in value position.
        if (docToken.stream == null && hasTag(docToken.start)) return
        for (k in 1 until stack.size) {
            val tok = stack[k]
            if (tok !is BlockMapToken && tok !is BlockSeqToken) return
            if (k > 1 && tok.stream == null) {
                val parent = stack[k - 1]
                when (parent) {
                    is BlockMapToken -> {
                        val last = parent.items.lastOrNull() ?: return
                        if (last.value != null || last.sep == null) return
                        if (hasTag(last.sep)) return
                    }
                    is BlockSeqToken -> {
                        val last = parent.items.lastOrNull() ?: return
                        if (last.value != null) return
                        if (hasTag(last.start)) return
                    }
                    else -> return
                }
            }
        }
        // Step A: open DocumentToken's streaming state if needed.
        val sDoc = (docToken.stream as? StreamDoc) ?: run {
            val dirs = directives.atDocument()
            val version = if (dirs.explicit) dirs.version else "1.2"
            val schema = if (version == "1.1") Schema(withCustomTags(YAML11_TAGS), emptyMap())
            else Schema(withCustomTags(CORE_TAGS.filter { options.merge || it !== MERGE }), knownTags)
            val ctx = Ctx(dirs, schema)
            val root = stack[1]
            val props = resolveProps(docToken.start, CstType.DOC_START, root, docToken.offset, 0, true, null)
            if (props.found != null) {
                dirs.docStart = true
                if (!props.hasNewline) error(props.end, "Block collection cannot start on same line with directives-end marker")
            }
            if (root is BlockSeqToken) checkBlockSeqProps(props)
            if (props.anchor != null && props.anchor.source.length <= 1) error(props.anchor, "Anchor cannot be an empty string")
            if (atDirectives && !dirs.docStart) error(docToken, "Missing directives-end/doc-start indicator line")
            val d = YDocument(null, intArrayOf(docToken.offset, docToken.offset, docToken.offset))
            doc?.let { docs.add(it) }
            doc = d
            atDirectives = false
            StreamDoc(ctx, d, dirs).also { docToken.stream = it }
        }
        val ctx = sDoc.ctx
        // Step B: ensure each open block collection along the path has a StreamColl, flushing finished items.
        for (k in 1 until stack.size) {
            val coll = stack[k] as CollectionToken
            if (coll.stream == null) {
                if (k > 1) {
                    val parent = stack[k - 1] as CollectionToken
                    val pStream = parent.stream as StreamColl
                    flushCompletedItems(parent, pStream, keepTail = 1)
                    openParentItem(parent, pStream, coll)
                }
                depth++
                if (ctx.atRoot) ctx.atRoot = false
                if (coll is BlockSeqToken && ctx.atKey) ctx.atKey = false
                coll.stream = when (coll) {
                    is BlockMapToken -> StreamMap(ctx, coll.offset, if (options.uniqueKeys) UniqueKeys() else null)
                    is BlockSeqToken -> StreamSeq(ctx, coll.offset)
                    else -> error("unreachable")
                }
            }
            val cStream = coll.stream as StreamColl
            if (k == stack.lastIndex) {
                // Keep the last 2 items untouched for atIndentedComment and pop()'s trailing-comment transfer.
                flushCompletedItems(coll, cStream, keepTail = 2)
            }
        }
    }

    private fun checkBlockSeqProps(props: Props) {
        val anchor = props.anchor
        val tagToken = props.tag
        val lastProp = if (anchor != null && tagToken != null) {
            if (anchor.offset > tagToken.offset) anchor else tagToken
        } else {
            anchor ?: tagToken
        }
        val nl = props.newlineAfterProp
        if (lastProp != null && (nl == null || nl.offset < lastProp.offset)) error(lastProp, "Missing newline after block sequence props")
    }

    private fun flushCompletedItems(coll: CollectionToken, state: StreamColl, keepTail: Int) {
        val count = coll.items.size - keepTail
        if (count <= 0) return
        when (coll) {
            is BlockMapToken -> {
                val ms = state as StreamMap
                for (i in 0 until count) {
                    val item = coll.items[i]
                    if (!item.streamed) processBlockMapItem(ms.ctx, coll, item, ms, null)
                }
            }
            is BlockSeqToken -> {
                val ss = state as StreamSeq
                for (i in 0 until count) {
                    val item = coll.items[i]
                    if (!item.streamed) processBlockSeqItem(ss.ctx, coll, item, ss, null)
                }
            }
            else -> {}
        }
        coll.items.subList(0, count).clear()
    }

    private fun openParentItem(parent: CollectionToken, state: StreamColl, child: CollectionToken) {
        val item = parent.items.last()
        if (item.streamed) return
        when (parent) {
            is BlockMapToken -> {
                val ms = state as StreamMap
                val start = item.start
                val key = item.key
                val sep = item.sep
                val keyProps = resolveProps(start, CstType.EXPLICIT_KEY_IND, key ?: sep?.firstOrNull(), ms.offset, parent.indent, true, null)
                val implicitKey = keyProps.found == null
                if (implicitKey) {
                    if (key != null) {
                        if (key.type == CstType.BLOCK_SEQ) error(ms.offset, "A block sequence may not be used as an implicit map key")
                        else if (key.type != CstType.ERROR && key.indent != parent.indent) error(ms.offset, "All mapping items must start at the same column")
                    }
                    if (keyProps.newlineAfterProp != null || containsNewline(key)) {
                        error(key ?: start.last(), "Implicit keys need to be on a single line")
                    }
                } else if (keyProps.found?.indent != parent.indent) {
                    error(ms.offset, "All mapping items must start at the same column")
                }
                ms.ctx.atKey = true
                val keyStart = keyProps.end
                val keyNode = if (key != null) composeNode(ms.ctx, key, keyProps) else composeEmptyNode(ms.ctx, keyStart, start, null, keyProps)
                ms.ctx.atKey = false
                if (ms.keys != null && !ms.keys.add(keyNode)) error(keyStart, "Map keys must be unique")
                val valueProps = resolveProps(sep ?: emptyList(), CstType.MAP_VALUE_IND, child, keyNode.range[2], parent.indent,
                    key == null || key.type == CstType.BLOCK_SCALAR, null)
                ms.offset = valueProps.end
                val found = valueProps.found
                if (found != null) {
                    if (implicitKey) {
                        if (child.type == CstType.BLOCK_MAP && !valueProps.hasNewline) error(ms.offset, "Nested mappings are not allowed in compact mappings")
                        if (options.strict && keyProps.start < found.offset - 1024) {
                            error(keyNode.range, "The : indicator must be at most 1024 chars after the start of an implicit block mapping key")
                        }
                    }
                } else if (implicitKey) {
                    error(keyNode.range, "Implicit map keys need to be followed by map values")
                }
                if (child is BlockSeqToken) checkBlockSeqProps(valueProps)
                if (valueProps.anchor != null && valueProps.anchor.source.length <= 1) error(valueProps.anchor, "Anchor cannot be an empty string")
                item.streamed = true
            }
            is BlockSeqToken -> {
                val ss = state as StreamSeq
                val props = resolveProps(item.start, CstType.SEQ_ITEM_IND, child, ss.offset, parent.indent, true, null)
                if (props.found == null) {
                    if (child.type == CstType.BLOCK_SEQ) error(props.end, "All sequence items must start at the same column")
                    else error(ss.offset, "Sequence item without - indicator")
                }
                if (child is BlockSeqToken) checkBlockSeqProps(props)
                if (props.anchor != null && props.anchor.source.length <= 1) error(props.anchor, "Anchor cannot be an empty string")
                item.streamed = true
            }
            else -> {}
        }
    }

    private fun finishStreamed(token: CollectionToken, parent: CstToken) {
        val state = token.stream as? StreamColl ?: return
        when (token) {
            is BlockMapToken -> {
                val ms = state as StreamMap
                for (item in token.items) if (!item.streamed) processBlockMapItem(ms.ctx, token, item, ms, null)
                val ce = ms.commentEnd
                if (ce != null && ce != 0 && ce < ms.offset) error(ce, "Map comment with trailing content")
            }
            is BlockSeqToken -> {
                val ss = state as StreamSeq
                for (item in token.items) if (!item.streamed) processBlockSeqItem(ss.ctx, token, item, ss, null)
            }
            else -> {}
        }
        val endOffset = (state as? StreamMap)?.commentEnd ?: state.offset
        val range = intArrayOf(token.offset, state.offset, endOffset)
        depth--
        token.items.clear()
        token.stream = null
        val done = StreamDoneToken(token.offset, range)
        when (parent) {
            is DocumentToken -> parent.value = done
            is CollectionToken -> {
                val pStream = parent.stream as? StreamColl
                if (pStream != null) pStream.offset = range[2]
                // Locate the item holding `token` (could be second-to-last if a trailing comment item was just appended).
                for (i in parent.items.lastIndex downTo 0) {
                    val it = parent.items[i]
                    if (it.value === token) {
                        it.start.clear()
                        it.key = null
                        it.sep = null
                        it.value = done
                        break
                    }
                }
            }
            else -> {}
        }
    }

    private fun next(token: CstToken) {
        when {
            token.type == CstType.DIRECTIVE -> {
                directives.add(token.source) { offset, message, warning ->
                    report(token.offset + offset, token.offset + token.source.length, message, warning)
                }
                atDirectives = true
            }
            token is DocumentToken -> {
                val sDoc = token.stream as? StreamDoc
                if (sDoc != null) {
                    val contentEnd = (token.value as? StreamDoneToken)?.range?.get(2) ?: token.offset
                    val end = resolveEnd(token.end, contentEnd, false)
                    sDoc.document.range[1] = contentEnd
                    sDoc.document.range[2] = end
                    decorate(sDoc.document)
                    token.stream = null
                    return
                }
                val (d, docStart) = composeDoc(token)
                if (atDirectives && !docStart) error(token, "Missing directives-end/doc-start indicator line")
                decorate(d)
                doc?.let { docs.add(it) }
                doc = d
                atDirectives = false
            }
            token.type == CstType.BYTE_ORDER_MARK || token.type == CstType.SPACE || token.type == CstType.COMMENT ||
                token.type == CstType.NEWLINE -> {}
            token is ErrorToken -> {
                val p = problem(token.offset, token.offset + token.source.length,
                    if (token.source.isNotEmpty()) "${token.message}: ${jsonQuote(token.source)}" else token.message, false)
                val d = doc
                if (atDirectives || d == null) errors.add(p) else d.errors.add(p)
            }
            token is DocEndToken -> {
                val d = doc
                if (d == null) {
                    error(token, "Unexpected doc-end without preceding document")
                    return
                }
                d.range[2] = resolveEnd(token.end, token.offset + token.source.length, options.strict)
                decorate(d)
            }
            else -> error(token, "Unsupported token ${token.type}")
        }
    }

    private fun composeDoc(token: DocumentToken): Pair<YDocument, Boolean> {
        val dirs = directives.atDocument()
        val version = if (dirs.explicit) dirs.version else "1.2"
        val schema = if (version == "1.1") Schema(withCustomTags(YAML11_TAGS), emptyMap())
        else Schema(withCustomTags(CORE_TAGS.filter { options.merge || it !== MERGE }), knownTags)
        val ctx = Ctx(dirs, schema)
        val start = token.start
        val value = token.value
        val props = resolveProps(start, CstType.DOC_START, value ?: token.end?.firstOrNull(), token.offset, 0, true, null)
        if (props.found != null) {
            dirs.docStart = true
            if (value != null && (value.type == CstType.BLOCK_MAP || value.type == CstType.BLOCK_SEQ) && !props.hasNewline) {
                error(props.end, "Block collection cannot start on same line with directives-end marker")
            }
        }
        val contents = if (value != null) composeNode(ctx, value, props) else composeEmptyNode(ctx, props.end, start, null, props)
        val contentEnd = contents.range[2]
        val end = resolveEnd(token.end, contentEnd, false)
        return YDocument(if (options.checkOnly) null else contents, intArrayOf(token.offset, contentEnd, end)) to dirs.docStart
    }

    private val knownTags = if (options.buffer) CORE_KNOWN_TAGS + (BINARY.tag to BINARY_BUFFER) else CORE_KNOWN_TAGS

    private fun withCustomTags(tags: List<TagDef>): MutableList<TagDef> {
        val all = tags.map { if (options.buffer && it === BINARY) BINARY_BUFFER else it }.toMutableList()
        if (options.includeTag) all.add(INCLUDE)
        return all
    }

    private fun resolveEnd(end: List<CstToken>?, offset: Int, reqSpace: Boolean): Int {
        var o = offset
        if (end != null) {
            var hasSpace = false
            for (token in end) {
                when (token.type) {
                    CstType.SPACE -> hasSpace = true
                    CstType.COMMENT -> if (reqSpace && !hasSpace) {
                        error(token, "Comments must be separated from other tokens by white space characters")
                    }
                    CstType.NEWLINE -> hasSpace = true
                    else -> error(token, "Unexpected ${token.type} at node end")
                }
                o += token.source.length
            }
        }
        return o
    }

    private fun endComment(end: List<CstToken>?): String {
        var comment = ""
        var sep = ""
        for (token in end ?: return "") {
            when (token.type) {
                CstType.COMMENT -> {
                    val cb = token.source.substring(1).ifEmpty { " " }
                    comment = if (comment.isEmpty()) cb else comment + sep + cb
                    sep = ""
                }
                CstType.NEWLINE -> if (comment.isNotEmpty()) sep += token.source
                else -> {}
            }
        }
        return comment
    }

    private fun resolveProps(
        tokens: List<CstToken>,
        indicator: CstType,
        next: CstToken?,
        offset: Int,
        parentIndent: Int,
        startOnNewline: Boolean,
        flow: String?,
    ): Props {
        var spaceBefore = false
        var atNewline = startOnNewline
        var hasSpace = startOnNewline
        var comment = ""
        var commentSep = ""
        var hasNewline = false
        var reqSpace = false
        var tab: CstToken? = null
        var anchor: CstToken? = null
        var tag: CstToken? = null
        var newlineAfterProp: CstToken? = null
        var comma: CstToken? = null
        var found: CstToken? = null
        var start: Int? = null
        for (token in tokens) {
            if (reqSpace) {
                if (token.type != CstType.SPACE && token.type != CstType.NEWLINE && token.type != CstType.COMMA) {
                    error(token.offset, "Tags and anchors must be separated from the next token by white space")
                }
                reqSpace = false
            }
            if (tab != null) {
                if (atNewline && token.type != CstType.COMMENT && token.type != CstType.NEWLINE) error(tab, "Tabs are not allowed as indentation")
                tab = null
            }
            when (token.type) {
                CstType.SPACE -> {
                    if (flow == null && (indicator != CstType.DOC_START || next?.type != CstType.FLOW_COLLECTION) && '\t' in token.source) tab = token
                    hasSpace = true
                }
                CstType.COMMENT -> {
                    if (!hasSpace) error(token, "Comments must be separated from other tokens by white space characters")
                    val cb = token.source.substring(1).ifEmpty { " " }
                    comment = if (comment.isEmpty()) cb else comment + commentSep + cb
                    commentSep = ""
                    atNewline = false
                }
                CstType.NEWLINE -> {
                    if (atNewline) {
                        if (comment.isNotEmpty()) comment += token.source
                        else if (found == null || indicator != CstType.SEQ_ITEM_IND) spaceBefore = true
                    } else {
                        commentSep += token.source
                    }
                    atNewline = true
                    hasNewline = true
                    if (anchor != null || tag != null) newlineAfterProp = token
                    hasSpace = true
                }
                CstType.ANCHOR -> {
                    if (anchor != null) error(token, "A node can have at most one anchor")
                    if (token.source.endsWith(':')) error(token.offset + token.source.length - 1, "Anchor ending in : is ambiguous", true)
                    anchor = token
                    if (start == null) start = token.offset
                    atNewline = false
                    hasSpace = false
                    reqSpace = true
                }
                CstType.TAG -> {
                    if (tag != null) error(token, "A node can have at most one tag")
                    tag = token
                    if (start == null) start = token.offset
                    atNewline = false
                    hasSpace = false
                    reqSpace = true
                }
                indicator -> {
                    if (anchor != null || tag != null) error(token, "Anchors and tags must be after the ${token.source} indicator")
                    if (found != null) error(token, "Unexpected ${token.source} in ${flow ?: "collection"}")
                    found = token
                    atNewline = indicator == CstType.SEQ_ITEM_IND || indicator == CstType.EXPLICIT_KEY_IND
                    hasSpace = false
                }
                else -> if (token.type == CstType.COMMA && flow != null) {
                    if (comma != null) error(token, "Unexpected , in $flow")
                    comma = token
                    atNewline = false
                    hasSpace = false
                } else {
                    error(token, "Unexpected ${token.type} token")
                    atNewline = false
                    hasSpace = false
                }
            }
        }
        val last = tokens.lastOrNull()
        val end = if (last != null) last.offset + last.source.length else offset
        if (reqSpace && next != null && next.type != CstType.SPACE && next.type != CstType.NEWLINE && next.type != CstType.COMMA &&
            (next.type != CstType.SCALAR || next.source != "")
        ) {
            error(next.offset, "Tags and anchors must be separated from the next token by white space")
        }
        val t = tab
        if (t != null && ((atNewline && t.indent <= parentIndent) || next?.type == CstType.BLOCK_MAP || next?.type == CstType.BLOCK_SEQ)) {
            error(t, "Tabs are not allowed as indentation")
        }
        return Props(comma, found, spaceBefore, comment, hasNewline, anchor, tag, newlineAfterProp, end, start ?: end)
    }

    private fun composeNode(ctx: Ctx, token: CstToken, props: Props): YNode {
        val anchor = props.anchor
        var isSrcToken = true
        var node: YNode? = null
        when {
            token.type == CstType.ALIAS -> {
                node = composeAlias(token)
                if (anchor != null || props.tag != null) error(token, "An alias node must not specify any properties")
            }
            token is StreamDoneToken -> {
                node = YCollection(false).also { it.range = token.range }
                isSrcToken = false
            }
            token is FlowScalarToken || token is BlockScalarToken -> {
                node = composeScalar(ctx, token, props.tag)
                if (anchor != null) node.anchor = anchor.source.substring(1)
            }
            token is CollectionToken -> if (depth >= nestingLimit) error(token, STACK_EXCEEDED) else try {
                depth++
                node = composeCollection(ctx, token, props)
                if (anchor != null) node.anchor = anchor.source.substring(1)
            } catch (e: RuntimeException) {
                error(token, e.message ?: e.toString())
            } catch (e: Error) {
                if (!isStackOverflow(e)) throw e
                error(token, STACK_EXCEEDED)
            } finally {
                depth--
            }
            else -> {
                error(token, if (token is ErrorToken) token.message else "Unsupported token (type: ${token.type})")
                isSrcToken = false
            }
        }
        if (node == null) node = composeEmptyNode(ctx, token.offset, null, null, props)
        if (anchor != null && node.anchor == "") error(anchor, "Anchor cannot be an empty string")
        if (props.comment.isNotEmpty()) {
            if (token.type == CstType.SCALAR && token.source == "") node.comment = props.comment else node.commentBefore = props.comment
        }
        if (isSrcToken) node.srcToken = token
        return node
    }

    private fun composeEmptyNode(ctx: Ctx, offset: Int, before: List<CstToken>?, pos: Int?, props: Props): YNode {
        val token = FlowScalarToken(CstType.SCALAR, emptyScalarPosition(offset, before, pos), -1, "")
        val node = composeScalar(ctx, token, props.tag)
        val anchor = props.anchor
        if (anchor != null) {
            node.anchor = anchor.source.substring(1)
            if (node.anchor == "") error(anchor, "Anchor cannot be an empty string")
        }
        if (props.comment.isNotEmpty()) {
            node.comment = props.comment
            node.range[2] = props.end
        }
        return node
    }

    private fun emptyScalarPosition(offset: Int, before: List<CstToken>?, pos: Int?): Int {
        var o = offset
        if (before != null) {
            var i = (pos ?: before.size) - 1
            while (i >= 0) {
                var st = before[i]
                if (st.type == CstType.SPACE || st.type == CstType.COMMENT || st.type == CstType.NEWLINE) {
                    o -= st.source.length
                    i--
                    continue
                }
                st = before.getOrNull(++i) ?: break
                while (st.type == CstType.SPACE) {
                    o += st.source.length
                    st = before.getOrNull(++i) ?: break
                }
                break
            }
        }
        return o
    }

    private fun composeAlias(token: CstToken): YAlias {
        val alias = YAlias(token.source.substring(1))
        if (alias.source == "") error(token.offset, "Alias cannot be an empty string")
        if (alias.source.endsWith(':')) error(token.offset + token.source.length - 1, "Alias ending in : is ambiguous", true)
        val valueEnd = token.offset + token.source.length
        val end = resolveEnd(token.end, valueEnd, options.strict)
        alias.range = intArrayOf(token.offset, valueEnd, end)
        alias.comment = endComment(token.end)
        return alias
    }

    private fun composeScalar(ctx: Ctx, token: CstToken, tagToken: CstToken?): YScalar {
        val r = if (token is BlockScalarToken) resolveBlockScalar(ctx, token) else resolveFlowScalar(token)
        val tagName = tagToken?.let { t -> ctx.directives.tagName(t.source) { error(t, it) } }
        val tag = when {
            tagToken != null && !tagName.isNullOrEmpty() -> findScalarTagByName(ctx.schema, r.value, tagName, tagToken)
            token.type == CstType.SCALAR -> findScalarTagByTest(ctx, r.value)
            else -> ctx.schema.scalar
        }
        val errorToken = tagToken ?: token
        val scalar = try {
            YScalar(tag.resolve(r.value) { error(errorToken, it) })
        } catch (e: IllegalArgumentException) {
            error(errorToken, e.message ?: "")
            YScalar(r.value)
        }
        scalar.range = r.range
        scalar.source = r.value
        if (r.type != null) scalar.type = r.type
        if (!tagName.isNullOrEmpty()) scalar.tag = tagName
        if (r.comment.isNotEmpty()) scalar.comment = r.comment
        return scalar
    }

    private fun findScalarTagByName(schema: Schema, value: String, tagName: String, tagToken: CstToken): ScalarTag {
        if (tagName == "!") return schema.scalar
        val matchWithTest = ArrayList<ScalarTag>()
        for (tag in schema.tags) {
            if (tag is ScalarTag && tag.tag == tagName) {
                if (tag.default != 0 && tag.test != null) matchWithTest.add(tag) else return tag
            }
        }
        for (tag in matchWithTest) if (tag.test?.matches(value) == true) return tag
        val kt = schema.knownTags[tagName]
        if (kt is ScalarTag) {
            schema.tags.add(kt.copy(default = 0, keepTest = false))
            return kt
        }
        error(tagToken, "Unresolved tag: $tagName", tagName != YAML_TAG + "str")
        return schema.scalar
    }

    private fun findScalarTagByTest(ctx: Ctx, value: String): ScalarTag {
        for (tag in ctx.schema.tags) {
            if (tag is ScalarTag && (tag.default == 1 || (ctx.atKey && tag.default == 2)) && tag.test?.matches(value) == true) return tag
        }
        return ctx.schema.scalar
    }

    private fun composeCollection(ctx: Ctx, token: CollectionToken, props: Props): YNode {
        val tagToken = props.tag
        val tagName = tagToken?.let { t -> ctx.directives.tagName(t.source) { error(t, it) } }
        if (token is BlockSeqToken) {
            val anchor = props.anchor
            val lastProp = if (anchor != null && tagToken != null) {
                if (anchor.offset > tagToken.offset) anchor else tagToken
            } else {
                anchor ?: tagToken
            }
            val nl = props.newlineAfterProp
            if (lastProp != null && (nl == null || nl.offset < lastProp.offset)) error(lastProp, "Missing newline after block sequence props")
        }
        val expType = when (token) {
            is BlockMapToken -> "map"
            is BlockSeqToken -> "seq"
            is FlowCollectionToken -> if (token.open.source == "{") "map" else "seq"
        }
        if (tagToken == null || tagName.isNullOrEmpty() || tagName == "!" ||
            (tagName == MAP.tag && expType == "map") || (tagName == SEQ.tag && expType == "seq")
        ) {
            return resolveCollection(ctx, token, tagName)
        }
        var tag = ctx.schema.tags.firstOrNull { it is CollectionTag && it.tag == tagName && it.collection == expType } as? CollectionTag
        if (tag == null) {
            val kt = ctx.schema.knownTags[tagName]
            if (kt is CollectionTag && kt.collection == expType) {
                ctx.schema.tags.add(kt.copy(default = 0))
                tag = kt
            } else {
                if (kt != null) {
                    val expects = if (kt is CollectionTag) kt.collection else "scalar"
                    error(tagToken, "${kt.tag} used for $expType collection, but expects $expects", true)
                } else {
                    error(tagToken, "Unresolved tag: $tagName", true)
                }
                return resolveCollection(ctx, token, tagName)
            }
        }
        val coll = resolveCollection(ctx, token, tagName)
        val node = tag.resolve(coll) { error(tagToken, it) }
        node.range = coll.range
        node.tag = tagName
        return node
    }

    private fun resolveCollection(ctx: Ctx, token: CollectionToken, tagName: String?): YCollection {
        val own = when (token) {
            is BlockMapToken -> MAP.tag
            is BlockSeqToken -> SEQ.tag
            is FlowCollectionToken -> if (token.open.source == "{") MAP.tag else SEQ.tag
        }
        val retainItems = !options.checkOnly || (!tagName.isNullOrEmpty() && tagName != "!" && tagName != own)
        val coll = when (token) {
            is BlockMapToken -> resolveBlockMap(ctx, token, retainItems)
            is BlockSeqToken -> resolveBlockSeq(ctx, token, retainItems)
            is FlowCollectionToken -> resolveFlowCollection(ctx, token, retainItems)
        }
        if (tagName == "!" || tagName == own) {
            coll.tag = own
            return coll
        }
        if (!tagName.isNullOrEmpty()) coll.tag = tagName
        return coll
    }

    /** O(1) duplicate-key set matching yaml's [strictEquals] semantics (1 === 1.0, -0.0 === +0.0, NaN !== NaN). */
    private class UniqueKeys {
        private var seen: HashSet<Any>? = null
        private var hasNull = false
        private var nonScalars: ArrayList<YNode>? = null

        fun add(key: YNode): Boolean {
            if (key !is YScalar) {
                val list = nonScalars ?: ArrayList<YNode>(2).also { nonScalars = it }
                if (list.any { it === key }) return false
                list.add(key)
                return true
            }
            val v = key.value
            if (v == null) {
                if (hasNull) return false
                hasNull = true
                return true
            }
            val canonical: Any = when (v) {
                is Double -> {
                    if (v.isNaN()) return true
                    if (v == 0.0) 0.0 else v
                }
                else -> v
            }
            val set = seen ?: HashSet<Any>(8).also { seen = it }
            return set.add(canonical)
        }
    }

    private fun processBlockMapItem(ctx: Ctx, bm: BlockMapToken, collItem: CstItem, state: StreamMap, retainTo: YCollection?) {
        val start = collItem.start
        val key = collItem.key
        val sep = collItem.sep
        val value = collItem.value
        val keyProps = resolveProps(start, CstType.EXPLICIT_KEY_IND, key ?: sep?.firstOrNull(), state.offset, bm.indent, true, null)
        val implicitKey = keyProps.found == null
        if (implicitKey) {
            if (key != null) {
                if (key.type == CstType.BLOCK_SEQ) error(state.offset, "A block sequence may not be used as an implicit map key")
                else if (key.type != CstType.ERROR && key.indent != bm.indent) error(state.offset, "All mapping items must start at the same column")
            }
            if (keyProps.anchor == null && keyProps.tag == null && sep == null) {
                state.commentEnd = keyProps.end
                if (retainTo != null && keyProps.comment.isNotEmpty()) {
                    retainTo.comment = if (retainTo.comment.isNotEmpty()) retainTo.comment + "\n" + keyProps.comment else keyProps.comment
                }
                return
            }
            if (keyProps.newlineAfterProp != null || containsNewline(key)) {
                error(key ?: start.last(), "Implicit keys need to be on a single line")
            }
        } else if (keyProps.found?.indent != bm.indent) {
            error(state.offset, "All mapping items must start at the same column")
        }
        ctx.atKey = true
        val keyStart = keyProps.end
        val keyNode = if (key != null) composeNode(ctx, key, keyProps) else composeEmptyNode(ctx, keyStart, start, null, keyProps)
        ctx.atKey = false
        if (state.keys != null && !state.keys.add(keyNode)) error(keyStart, "Map keys must be unique")
        val valueProps = resolveProps(sep ?: emptyList(), CstType.MAP_VALUE_IND, value, keyNode.range[2], bm.indent,
            key == null || key.type == CstType.BLOCK_SCALAR, null)
        state.offset = valueProps.end
        val found = valueProps.found
        if (found != null) {
            if (implicitKey) {
                if (value?.type == CstType.BLOCK_MAP && !valueProps.hasNewline) error(state.offset, "Nested mappings are not allowed in compact mappings")
                if (options.strict && keyProps.start < found.offset - 1024) {
                    error(keyNode.range, "The : indicator must be at most 1024 chars after the start of an implicit block mapping key")
                }
            }
            val valueNode = if (value != null) composeNode(ctx, value, valueProps) else composeEmptyNode(ctx, state.offset, sep, null, valueProps)
            state.offset = valueNode.range[2]
            if (retainTo != null) retainTo.items.add(YPair(keyNode, valueNode).also { it.srcToken = collItem })
        } else {
            if (implicitKey) error(keyNode.range, "Implicit map keys need to be followed by map values")
            if (retainTo != null) {
                if (valueProps.comment.isNotEmpty()) {
                    keyNode.comment = if (keyNode.comment.isNotEmpty()) keyNode.comment + "\n" + valueProps.comment else valueProps.comment
                }
                retainTo.items.add(YPair(keyNode).also { it.srcToken = collItem })
            }
        }
    }

    private fun resolveBlockMap(ctx: Ctx, bm: BlockMapToken, retainItems: Boolean): YCollection {
        val map = YCollection(true)
        if (ctx.atRoot) ctx.atRoot = false
        val state = StreamMap(ctx, bm.offset, if (options.uniqueKeys) UniqueKeys() else null)
        val retainTo = if (retainItems) map else null
        for (collItem in bm.items) processBlockMapItem(ctx, bm, collItem, state, retainTo)
        val ce = state.commentEnd
        if (ce != null && ce != 0 && ce < state.offset) error(ce, "Map comment with trailing content")
        map.range = intArrayOf(bm.offset, state.offset, ce ?: state.offset)
        return map
    }

    private fun processBlockSeqItem(ctx: Ctx, bs: BlockSeqToken, item: CstItem, state: StreamSeq, retainTo: YCollection?) {
        val start = item.start
        val value = item.value
        val props = resolveProps(start, CstType.SEQ_ITEM_IND, value, state.offset, bs.indent, true, null)
        if (props.found == null) {
            if (props.anchor != null || props.tag != null || value != null) {
                if (value?.type == CstType.BLOCK_SEQ) error(props.end, "All sequence items must start at the same column")
                else error(state.offset, "Sequence item without - indicator")
            } else {
                if (retainTo != null && props.comment.isNotEmpty()) retainTo.comment = props.comment
                state.offset = props.end
                return
            }
        }
        val node = if (value != null) composeNode(ctx, value, props) else composeEmptyNode(ctx, props.end, start, null, props)
        state.offset = node.range[2]
        if (retainTo != null) retainTo.items.add(node)
    }

    private fun resolveBlockSeq(ctx: Ctx, bs: BlockSeqToken, retainItems: Boolean): YCollection {
        val seq = YCollection(false)
        if (ctx.atRoot) ctx.atRoot = false
        if (ctx.atKey) ctx.atKey = false
        val state = StreamSeq(ctx, bs.offset)
        val retainTo = if (retainItems) seq else null
        var commentEnd: Int? = null
        var valueEnd = bs.offset
        for (item in bs.items) {
            val before = state.offset
            val start = item.start
            val value = item.value
            val props = resolveProps(start, CstType.SEQ_ITEM_IND, value, state.offset, bs.indent, true, null)
            if (props.found == null) {
                if (props.anchor != null || props.tag != null || value != null) {
                    if (value?.type == CstType.BLOCK_SEQ) error(props.end, "All sequence items must start at the same column")
                    else error(state.offset, "Sequence item without - indicator")
                } else {
                    commentEnd = props.end
                    if (retainTo != null && props.comment.isNotEmpty()) retainTo.comment = props.comment
                    continue
                }
            }
            val node = if (value != null) composeNode(ctx, value, props) else composeEmptyNode(ctx, props.end, start, null, props)
            state.offset = node.range[2]
            valueEnd = state.offset
            if (retainTo != null) retainTo.items.add(node)
        }
        seq.range = intArrayOf(bs.offset, valueEnd, commentEnd ?: valueEnd)
        return seq
    }

    private fun resolveFlowCollection(ctx: Ctx, fc: FlowCollectionToken, retainItems: Boolean): YCollection {
        val isMap = fc.open.source == "{"
        val fcName = if (isMap) "flow map" else "flow sequence"
        val coll = YCollection(isMap)
        coll.flow = true
        val keys = if (isMap && options.uniqueKeys) UniqueKeys() else null
        var hasAnyItem = false
        val atRoot = ctx.atRoot
        if (atRoot) ctx.atRoot = false
        if (ctx.atKey) ctx.atKey = false
        var offset = fc.offset + fc.open.source.length
        val items = fc.items
        for (i in items.indices) {
            val collItem = items[i]
            val start = collItem.start
            val key = collItem.key
            val sep = collItem.sep
            val value = collItem.value
            val props = resolveProps(start, CstType.EXPLICIT_KEY_IND, key ?: sep?.firstOrNull(), offset, fc.indent, false, fcName)
            if (props.found == null) {
                if (props.anchor == null && props.tag == null && sep == null && value == null) {
                    if (i == 0 && props.comma != null) error(props.comma, "Unexpected , in $fcName")
                    else if (i < items.size - 1) error(props.start, "Unexpected empty item in $fcName")
                    if (retainItems && props.comment.isNotEmpty()) {
                        coll.comment = if (coll.comment.isNotEmpty()) coll.comment + "\n" + props.comment else props.comment
                    }
                    offset = props.end
                    continue
                }
                if (!isMap && options.strict && key != null && containsNewline(key)) {
                    error(key, "Implicit keys of flow sequence pairs need to be on a single line")
                }
            }
            if (i == 0) {
                if (props.comma != null) error(props.comma, "Unexpected , in $fcName")
            } else {
                if (props.comma == null) error(props.start, "Missing , between $fcName items")
                if (props.comment.isNotEmpty()) {
                    var prevItemComment = ""
                    for (st in start) {
                        if (st.type == CstType.COMMA || st.type == CstType.SPACE) continue
                        if (st.type == CstType.COMMENT) prevItemComment = st.source.substring(1)
                        break
                    }
                    if (prevItemComment.isNotEmpty()) {
                        if (!hasAnyItem) throw IllegalStateException("Cannot read properties of undefined (reading 'comment')")
                        if (retainItems) {
                            val p = when (val prev = coll.items.last()) {
                                is YPair -> prev.value ?: prev.key
                                is YNode -> prev
                            }
                            p.comment = if (p.comment.isNotEmpty()) p.comment + "\n" + prevItemComment else prevItemComment
                        }
                        props.comment = props.comment.substring(minOf(props.comment.length, prevItemComment.length + 1))
                    }
                }
            }
            if (!isMap && sep == null && props.found == null) {
                val valueNode = if (value != null) composeNode(ctx, value, props) else composeEmptyNode(ctx, props.end, sep, null, props)
                if (retainItems) coll.items.add(valueNode)
                hasAnyItem = true
                offset = valueNode.range[2]
                if (isBlock(value)) error(valueNode.range, BLOCK_MSG)
            } else {
                ctx.atKey = true
                val keyStart = props.end
                val keyNode = if (key != null) composeNode(ctx, key, props) else composeEmptyNode(ctx, keyStart, start, null, props)
                if (isBlock(key)) error(keyNode.range, BLOCK_MSG)
                ctx.atKey = false
                val valueProps = resolveProps(sep ?: emptyList(), CstType.MAP_VALUE_IND, value, keyNode.range[2], fc.indent, false, fcName)
                val found = valueProps.found
                if (found != null) {
                    if (!isMap && props.found == null && options.strict) {
                        if (sep != null) {
                            for (st in sep) {
                                if (st === found) break
                                if (st.type == CstType.NEWLINE) {
                                    error(st, "Implicit keys of flow sequence pairs need to be on a single line")
                                    break
                                }
                            }
                        }
                        if (props.start < found.offset - 1024) {
                            error(found, "The : indicator must be at most 1024 chars after the start of an implicit flow sequence key")
                        }
                    }
                } else if (value != null) {
                    if (value.type != CstType.FLOW_COLLECTION && !isBlock(value) && value.source.startsWith(":")) {
                        error(value, "Missing space after : in $fcName")
                    } else {
                        error(valueProps.start, "Missing , or : between $fcName items")
                    }
                }
                val valueNode = when {
                    value != null -> composeNode(ctx, value, valueProps)
                    found != null -> composeEmptyNode(ctx, valueProps.end, sep, null, valueProps)
                    else -> null
                }
                if (valueNode != null) {
                    if (isBlock(value)) error(valueNode.range, BLOCK_MSG)
                } else if (retainItems && valueProps.comment.isNotEmpty()) {
                    keyNode.comment = if (keyNode.comment.isNotEmpty()) keyNode.comment + "\n" + valueProps.comment else valueProps.comment
                }
                if (isMap) {
                    if (keys != null && !keys.add(keyNode)) error(keyStart, "Map keys must be unique")
                    if (retainItems) coll.items.add(YPair(keyNode, valueNode).also { it.srcToken = collItem })
                } else if (retainItems) {
                    val pair = YPair(keyNode, valueNode).also { it.srcToken = collItem }
                    val map = YCollection(true)
                    map.flow = true
                    map.items.add(pair)
                    val endRange = (valueNode ?: keyNode).range
                    map.range = intArrayOf(keyNode.range[0], endRange[1], endRange[2])
                    coll.items.add(map)
                }
                hasAnyItem = true
                offset = valueNode?.range?.get(2) ?: valueProps.end
            }
        }
        val expectedEnd = if (isMap) "}" else "]"
        val end = fc.end
        val ce = end.firstOrNull()
        val ee = if (end.isEmpty()) ArrayList() else ArrayList(end.subList(1, end.size))
        var cePos = offset
        if (ce?.source == expectedEnd) {
            cePos = ce.offset + ce.source.length
        } else {
            val name = fcName.replaceFirstChar { it.uppercase() }
            error(offset, if (atRoot) "$name must end with a $expectedEnd"
            else "$name in block collection must be sufficiently indented and end with a $expectedEnd")
            if (ce != null && ce.source.length != 1) ee.add(0, ce)
        }
        if (ee.isNotEmpty()) {
            val endOffset = resolveEnd(ee, cePos, options.strict)
            val comment = endComment(ee)
            if (comment.isNotEmpty()) coll.comment = if (coll.comment.isNotEmpty()) coll.comment + "\n" + comment else comment
            coll.range = intArrayOf(fc.offset, cePos, endOffset)
        } else {
            coll.range = intArrayOf(fc.offset, cePos, cePos)
        }
        return coll
    }

    private fun resolveFlowScalar(scalar: CstToken): ScalarResult {
        val offset = scalar.offset
        val source = scalar.source
        val onError = { rel: Int, msg: String -> error(offset + rel, msg) }
        val type: ScalarType
        val value: String
        when (scalar.type) {
            CstType.SCALAR -> {
                type = ScalarType.PLAIN
                value = plainValue(source, onError)
            }
            CstType.SINGLE_QUOTED_SCALAR -> {
                type = ScalarType.QUOTE_SINGLE
                if (source.last() != '\'' || source.length == 1) onError(source.length, "Missing closing 'quote")
                value = foldLines(if (source.length >= 2) source.substring(1, source.length - 1) else "").replace("''", "'")
            }
            else -> {
                type = ScalarType.QUOTE_DOUBLE
                value = doubleQuotedValue(source, onError)
            }
        }
        val valueEnd = offset + source.length
        val end = resolveEnd(scalar.end, valueEnd, options.strict)
        return ScalarResult(value, type, endComment(scalar.end), intArrayOf(offset, valueEnd, end))
    }

    private fun plainValue(source: String, onError: (Int, String) -> Unit): String {
        val badChar = when (source.getOrNull(0)) {
            '\t' -> "a tab character"
            ',' -> "flow indicator character ,"
            '%' -> "directive indicator character %"
            '|', '>' -> "block scalar indicator ${source[0]}"
            '@', '`' -> "reserved character ${source[0]}"
            else -> ""
        }
        if (badChar.isNotEmpty()) onError(0, "Plain value cannot start with $badChar")
        return foldLines(source)
    }

    private fun doubleQuotedValue(source: String, onError: (Int, String) -> Unit): String {
        val res = StringBuilder()
        var i = 1
        while (i < source.length - 1) {
            val ch = source[i]
            if (ch == '\r' && source.getOrNull(i + 1) == '\n') {
                i++
                continue
            }
            if (ch == '\n') {
                var fold = ""
                var o = i
                var c = source.getOrNull(o + 1)
                while (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    if (c == '\r' && source.getOrNull(o + 2) != '\n') break
                    if (c == '\n') fold += "\n"
                    o += 1
                    c = source.getOrNull(o + 1)
                }
                res.append(fold.ifEmpty { " " })
                i = o
            } else if (ch == '\\') {
                var next = source.getOrNull(++i)
                val cc = ESCAPE_CODES[next]
                if (cc != null) {
                    res.append(cc)
                } else if (next == '\n') {
                    next = source.getOrNull(i + 1)
                    while (next == ' ' || next == '\t') next = source.getOrNull(++i + 1)
                } else if (next == '\r' && source.getOrNull(i + 1) == '\n') {
                    next = source.getOrNull(++i + 1)
                    while (next == ' ' || next == '\t') next = source.getOrNull(++i + 1)
                } else if (next == 'x' || next == 'u' || next == 'U') {
                    val length = if (next == 'x') 2 else if (next == 'u') 4 else 8
                    val cc2 = source.substring(minOf(i + 1, source.length), minOf(i + 1 + length, source.length))
                    val code = if (cc2.length == length && cc2.all { it.digitToIntOrNull(16) != null }) cc2.toLong(16) else -1L
                    if (code in 0..0x10FFFF) {
                        res.appendCodePointOf(code.toInt())
                    } else {
                        onError(i - 1, "Invalid escape sequence ${source.substring(i - 1, minOf(source.length, i + 1 + length))}")
                        res.append(source, i - 1, minOf(source.length, i + 1 + length))
                    }
                    i += length
                } else {
                    val raw = source.substring(i - 1, minOf(source.length, i + 1))
                    onError(i - 1, "Invalid escape sequence $raw")
                    res.append(raw)
                }
            } else if (ch == ' ' || ch == '\t') {
                val wsStart = i
                var next = source.getOrNull(i + 1)
                while (next == ' ' || next == '\t') next = source.getOrNull(++i + 1)
                if (next != '\n' && !(next == '\r' && source.getOrNull(i + 2) == '\n')) {
                    if (i > wsStart) res.append(source, wsStart, i + 1) else res.append(ch)
                }
            } else {
                res.append(ch)
            }
            i++
        }
        if (source.last() != '"' || source.length == 1) onError(source.length, "Missing closing \"quote")
        return res.toString()
    }

    private fun resolveBlockScalar(ctx: Ctx, scalar: BlockScalarToken): ScalarResult {
        val start = scalar.offset
        val props = scalar.props
        val headerToken = props[0]
        if (headerToken.type != CstType.BLOCK_SCALAR_HEADER) {
            error(headerToken, "Block scalar header not found")
            return ScalarResult("", null, "", intArrayOf(start, start, start))
        }
        val header = headerToken.source
        val mode = header[0]
        var headerIndent = 0
        var chomp = ' '
        var headerError = -1
        for (i in 1 until header.length) {
            val ch = header[i]
            if (chomp == ' ' && (ch == '-' || ch == '+')) {
                chomp = ch
            } else {
                val n = if (ch in '1'..'9') ch - '0' else 0
                if (headerIndent == 0 && n != 0) headerIndent = n
                else if (headerError == -1) headerError = start + i
            }
        }
        if (headerError != -1) error(headerError, "Block scalar header includes extra characters: $header")
        var hasSpace = false
        var comment = ""
        var length = header.length
        for (i in 1 until props.size) {
            val token = props[i]
            when (token.type) {
                CstType.SPACE -> {
                    hasSpace = true
                    length += token.source.length
                }
                CstType.NEWLINE -> length += token.source.length
                CstType.COMMENT -> {
                    if (options.strict && !hasSpace) error(token, "Comments must be separated from other tokens by white space characters")
                    length += token.source.length
                    comment = token.source.substring(1)
                }
                // A token yaml popped into the block scalar's props where it found no place for it.
                CstType.ERROR -> {
                    error(token, (token as? ErrorToken)?.message.orEmpty())
                    length += token.source.length
                }
                else -> {
                    error(token, "Unexpected token in block scalar header: ${token.type}")
                    length += token.source.length
                }
            }
        }
        val type = if (mode == '>') ScalarType.BLOCK_FOLDED else ScalarType.BLOCK_LITERAL
        val source = scalar.source
        val lines = if (source.isNotEmpty()) source.split('\n').map { line ->
            val sp = line.indexOfFirst { it != ' ' }.let { if (it == -1) line.length else it }
            line.substring(0, sp) to line.substring(sp)
        } else emptyList()
        var chompStart = lines.size
        for (i in lines.indices.reversed()) {
            val content = lines[i].second
            if (content == "" || content == "\r") chompStart = i else break
        }
        if (chompStart == 0) {
            val value = if (chomp == '+' && lines.isNotEmpty()) "\n".repeat(maxOf(1, lines.size - 1)) else ""
            val end = start + length + source.length
            return ScalarResult(value, type, comment, intArrayOf(start, end, end))
        }
        var trimIndent = scalar.indent + headerIndent
        var offset = scalar.offset + length
        var contentStart = 0
        for (i in 0 until chompStart) {
            val (indent, content) = lines[i]
            if (content == "" || content == "\r") {
                if (headerIndent == 0 && indent.length > trimIndent) trimIndent = indent.length
            } else {
                if (indent.length < trimIndent) {
                    error(offset + indent.length, "Block scalars with more-indented leading empty lines must use an explicit indentation indicator")
                }
                if (headerIndent == 0) trimIndent = indent.length
                contentStart = i
                if (trimIndent == 0 && !ctx.atRoot) error(offset, "Block scalar values in collections must be indented")
                break
            }
            offset += indent.length + content.length + 1
        }
        for (i in lines.indices.reversed()) {
            if (i < chompStart) break
            if (lines[i].first.length > trimIndent) chompStart = i + 1
        }
        val value = StringBuilder()
        var sep = ""
        var prevMoreIndented = false
        for (i in 0 until contentStart) value.append(lines[i].first.jsSlice(trimIndent)).append('\n')
        for (i in contentStart until chompStart) {
            var (indent, content) = lines[i]
            offset += indent.length + content.length + 1
            val crlf = content.endsWith('\r')
            if (crlf) content = content.dropLast(1)
            if (content.isNotEmpty() && indent.length < trimIndent) {
                val src = if (headerIndent != 0) "explicit indentation indicator" else "first line"
                error(offset - content.length - (if (crlf) 2 else 1), "Block scalar lines must not be less indented than their $src")
                indent = ""
            }
            if (type == ScalarType.BLOCK_LITERAL) {
                value.append(sep).append(indent.jsSlice(trimIndent)).append(content)
                sep = "\n"
            } else if (indent.length > trimIndent || content.startsWith('\t')) {
                if (sep == " ") sep = "\n" else if (!prevMoreIndented && sep == "\n") sep = "\n\n"
                value.append(sep).append(indent.jsSlice(trimIndent)).append(content)
                sep = "\n"
                prevMoreIndented = true
            } else if (content == "") {
                if (sep == "\n") value.append('\n') else sep = "\n"
            } else {
                value.append(sep).append(content)
                sep = " "
                prevMoreIndented = false
            }
        }
        when (chomp) {
            '-' -> {}
            '+' -> {
                for (i in chompStart until lines.size) value.append('\n').append(lines[i].first.jsSlice(trimIndent))
                if (value.lastOrNull() != '\n') value.append('\n')
            }
            else -> value.append('\n')
        }
        val end = start + length + source.length
        return ScalarResult(value.toString(), type, comment, intArrayOf(start, end, end))
    }

    private companion object {
        /** JS `slice(n)`, which counts a negative [n] from the end. */
        fun String.jsSlice(n: Int) = substring(if (n < 0) maxOf(0, length + n) else minOf(n, length))

        const val BLOCK_MSG = "Block collections are not allowed within flow collections"

        val ESCAPE_CODES = mapOf(
            '0' to "\u0000", 'a' to "\u0007", 'b' to "\b", 'e' to "\u001b", 'f' to "\u000c", 'n' to "\n", 'r' to "\r",
            't' to "\t", 'v' to "\u000b", 'N' to "\u0085", '_' to "\u00a0", 'L' to "\u2028", 'P' to "\u2029", ' ' to " ",
            '"' to "\"", '/' to "/", '\\' to "\\", '\t' to "\t",
        )

        fun isBlock(token: CstToken?) = token != null && (token.type == CstType.BLOCK_MAP || token.type == CstType.BLOCK_SEQ)

        fun containsNewline(key: CstToken?): Boolean = when (key) {
            null -> false
            is FlowScalarToken -> '\n' in key.source || key.end?.any { it.type == CstType.NEWLINE } == true
            is FlowCollectionToken -> key.items.any { it ->
                it.start.any { st -> st.type == CstType.NEWLINE } || it.sep?.any { st -> st.type == CstType.NEWLINE } == true ||
                    containsNewline(it.key) || containsNewline(it.value)
            }
            else -> true
        }

        /** yaml's foldLines over text without carriage returns. */
        fun foldLines(source: String): String {
            val firstNl = source.indexOf('\n')
            if (firstNl == -1) return source
            val res = StringBuilder(source.substring(0, firstNl).trimEnd(' ', '\t'))
            var sep = " "
            var pos = firstNl + 1
            while (true) {
                val nl = source.indexOf('\n', pos)
                if (nl == -1) break
                val line = source.substring(pos, nl).trim(' ', '\t')
                if (line.isEmpty()) {
                    if (sep == "\n") res.append(sep) else sep = "\n"
                } else {
                    res.append(sep).append(line)
                    sep = " "
                }
                pos = nl + 1
            }
            return res.append(sep).append(source.substring(pos).trimStart(' ', '\t')).toString()
        }

        fun jsonQuote(s: String) = buildString {
            append('"')
            for (c in s) when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u").append(hex(c.code, 4).lowercase()) else append(c)
            }
            append('"')
        }
    }
}
