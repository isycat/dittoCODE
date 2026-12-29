package ditto.ide.toml

import ditto.ide.code.LinesText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every file of toml-test's TOML 1.1.0 list (src/jvmTest/resources/toml-test): each valid file reads with no error and
 * decodes to the values its JSON gives; each invalid file gives an error. Files that are invalid UTF-8 are refused
 * as an editor reads them: the text cannot be decoded at all.
 */
class TomlConformanceTest {
    private fun resource(path: String): ByteArray =
        TomlConformanceTest::class.java.getResourceAsStream("/toml-test/$path")!!.use { it.readBytes() }

    private val files = String(resource("files-toml-1.1.0")).lines().filter(String::isNotBlank)

    /** The text as an editor holds it; none where the bytes are no UTF-8. */
    private fun text(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun errors(text: String): List<TomlError> = TomlSyntax.read(text).let { it.errors + TomlTables.of(it).errors }

    @Test
    fun everyValidFileReadsAsItsJsonSays() {
        val valid = files.filter { it.startsWith("valid/") && it.endsWith(".toml") }
        assertTrue(valid.size > 200)
        val wrong = valid.mapNotNull { path ->
            val text = text(resource(path)) ?: return@mapNotNull "$path: not UTF-8"
            val syntax = TomlSyntax.read(text)
            val tables = TomlTables.of(syntax)
            val errors = syntax.errors + tables.errors
            if (errors.isNotEmpty()) return@mapNotNull "$path: $errors"
            val expected = Json.parseToJsonElement(String(resource(path.removeSuffix(".toml") + ".json")))
            val got = tagged(tables.root)
            if (!same(expected, got)) "$path: got $got" else null
        }
        assertEquals(emptyList(), wrong, "${wrong.size} of ${valid.size} valid files")
    }

    @Test
    fun everyInvalidFileGivesAnError() {
        val invalid = files.filter { it.startsWith("invalid/") }
        assertTrue(invalid.size > 400)
        val wrong = invalid.filter { path -> text(resource(path))?.let { errors(it).isEmpty() } ?: false }
        assertEquals(emptyList(), wrong, "${wrong.size} of ${invalid.size} invalid files read without an error")
    }

    @Test
    fun errorsSayWhereAndReadingGoesOn() {
        val syntax = TomlSyntax.read("a = 1\nb = \nc = 'x\nd = true\n")
        assertEquals(listOf(10, 15), syntax.errors.map { it.start })
        assertEquals(listOf("a", "b", "c", "d"), syntax.statements.map { (it as TomlSyntax.Pair).key.toString() })
        val tables = TomlTables.of(TomlSyntax.read("[t]\nk = 1\n[t]\nk = 2\n"))
        assertEquals(listOf(11), tables.errors.map { it.start })
    }

    private fun messages(text: String) = TomlChecks.problems(text).map { text.substring(it.start, it.end) to it.message }

    @Test
    fun anErrorInsideAnArrayIsOneErrorAndTheArrayReadsOn() {
        val text = "deps = [\n  \"b\" \"c\",\n  \"d\",\n]\nnext = 1\n"
        assertEquals(listOf("\"" to "Expected ',' or ']' after the array's value, found '\"'."), messages(text))
        val tables = TomlTables.of(TomlSyntax.read(text))
        assertEquals(listOf("deps", "next"), tables.root.entries.keys.toList())
    }

    @Test
    fun anArrayLeftOpenEndsBeforeTheNextStatement() {
        val text = "a = [1, 2\n[b]\nc = 1\nd = [\n  3,\ne = 2\n"
        assertEquals(listOf("[" to "The array is never closed with ']'.", "[" to "The array is never closed with ']'."), messages(text))
        val root = TomlTables.of(TomlSyntax.read(text)).root
        assertEquals(listOf("a", "b"), root.entries.keys.toList())
        assertEquals(listOf("c", "d", "e"), (root["b"] as TomlTables.Table).entries.keys.toList())
    }

    @Test
    fun aBadEscapeInAMultiLineStringIsOneError() {
        val text = "re = \"\"\"\n\\d+\nand more\n\"\"\"\nnext = 1\n"
        assertEquals(listOf("\\d" to "'\\d' is no escape TOML has: \\b \\t \\n \\f \\r \\e \\\" \\\\ \\xHH \\uHHHH and \\UHHHHHHHH are."), messages(text))
    }

    @Test
    fun aBrokenHeadersPairsAreNoOtherTables() {
        val text = "[a]\nx = 1\n[b\nx = 2\n"
        assertEquals(listOf("\n" to "Expected ']' to close the table's header."), messages(text))
        assertEquals(listOf("\nx = 1"), TomlFolding.regions(text).map { text.substring(it.start, it.end) })
    }

    @Test
    fun aKeyWhoseValueIsWrongIsStillDefined() {
        val text = "a = 01\na = 2\n"
        assertEquals(
            listOf("01" to "'01' is no number, date or time as TOML writes them: no leading zeros, '_' only between digits.", "a" to "Key 'a' is defined twice."),
            messages(text).let { listOf(it[0], it[1]) },
        )
        assertEquals(7, TomlChecks.problems(text)[1].start)
    }

    @Test
    fun streamProblemsMatchesFullProblemsOnEveryConformanceFile() {
        fun signature(problems: List<TomlError>) = problems.map { listOf(it.start, it.end, it.error, it.message) }
        val tomlFiles = files.filter { it.endsWith(".toml") }
        assertTrue(tomlFiles.size > 600)
        val diffs = tomlFiles.mapNotNull { path ->
            val text = text(resource(path)) ?: return@mapNotNull null
            val expected = signature(TomlChecks.problems(text))
            val streamed = signature(TomlChecks.streamProblems(text))
            if (streamed != expected) return@mapNotNull "$path (String): expected $expected, got $streamed"
            val lines = text.split('\n')
            val fromLines = signature(TomlChecks.streamProblems(LinesText(lines, text.length)))
            if (fromLines != expected) "$path (LinesText): expected $expected, got $fromLines" else null
        }
        assertEquals(emptyList(), diffs, "${diffs.size} of ${tomlFiles.size} conformance files differed")
    }

    @Test
    fun streamProblemsMatchesFullProblemsOnNestedInlineArraysAndRepeatedArrayTables() {
        val samples = listOf(
            "a = 1\na = [{ x = 1, x = 2 }]\n",
            "a = [{ x = 1, x = 2 }, { y = 3 }]\n",
            "a = { b = 1 }\n[a]\nc = 2\n[a.d]\ne = 3\n[[a]]\nf = 4\n",
            "[[items]]\nname = \"first\"\n[items.sub]\nx = 1\n[[items]]\nname = \"second\"\n[items.sub]\nx = 2\n[items.sub]\nx = 3\n",
        )
        for (sample in samples) {
            val expected = TomlChecks.problems(sample).map { listOf(it.start, it.end, it.error, it.message) }
            val streamed = TomlChecks.streamProblems(sample).map { listOf(it.start, it.end, it.error, it.message) }
            assertEquals(expected, streamed, "sample:\n$sample")
        }
    }

    @Test
    fun streamProblemsStopsWhenLinesTextJobIsCancelled() {
        val lines = List(5_000) { i -> "[[items]]\nid = $i\nname = \"item-$i\"" }
        val length = lines.sumOf { it.length } + lines.size - 1
        val job = Job().apply { cancel() }
        var cancelled = false
        try {
            TomlChecks.streamProblems(LinesText(lines, length, job))
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    /** toml-test's tagged JSON of a node. */
    private fun tagged(node: TomlTables.Node): JsonElement = when (node) {
        is TomlTables.Table -> JsonObject(node.entries.mapValues { tagged(it.value) })
        is TomlTables.Array -> JsonArray(node.items.map(::tagged))
        is TomlTables.Leaf -> when (val v = node.value) {
            is TomlSyntax.StringValue -> tag("string", v.value)
            is TomlSyntax.IntegerValue -> tag("integer", v.value.toString())
            is TomlSyntax.FloatValue -> tag("float", v.value.toString())
            is TomlSyntax.BoolValue -> tag("bool", v.value.toString())
            is TomlSyntax.DateTimeValue -> tag(
                when (v.kind) {
                    TomlSyntax.DateTimeKind.OFFSET_DATE_TIME -> "datetime"
                    TomlSyntax.DateTimeKind.LOCAL_DATE_TIME -> "datetime-local"
                    TomlSyntax.DateTimeKind.LOCAL_DATE -> "date-local"
                    TomlSyntax.DateTimeKind.LOCAL_TIME -> "time-local"
                },
                v.text,
            )
            else -> error("not a leaf: $v")
        }
    }

    private fun tag(type: String, value: String) = JsonObject(mapOf("type" to JsonPrimitive(type), "value" to JsonPrimitive(value)))

    private fun same(a: JsonElement, b: JsonElement): Boolean = when {
        a is JsonObject && b is JsonObject && a.keys == setOf("type", "value") && a["value"] is JsonPrimitive ->
            b.keys == a.keys && a["type"] == b["type"] && sameValue(a["type"]!!.jsonPrimitive.content, a["value"]!!.jsonPrimitive.content, b["value"]!!.jsonPrimitive.content)
        a is JsonObject && b is JsonObject -> a.keys == b.keys && a.keys.all { same(a[it]!!, b[it]!!) }
        a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
        else -> false
    }

    private fun sameValue(type: String, expected: String, got: String): Boolean = when (type) {
        "float" -> number(expected).let { e -> val g = number(got); if (e.isNaN()) g.isNaN() else e == g }
        "integer" -> expected.toLong() == got.toLong()
        "datetime", "datetime-local", "date-local", "time-local" -> moment(expected) == moment(got)
        else -> expected == got
    }

    private fun number(text: String): Double = when (text) {
        "inf", "+inf", "Infinity" -> Double.POSITIVE_INFINITY
        "-inf", "-Infinity" -> Double.NEGATIVE_INFINITY
        "nan", "+nan", "-nan", "NaN" -> Double.NaN
        else -> text.toDouble()
    }

    /** A date and time as toml-test writes it: T and Z upper case, seconds given, a fraction's trailing zeros left out. */
    private fun moment(text: String): String {
        var t = text.uppercase()
        if (t.length > 10 && t[10] == ' ') t = t.substring(0, 10) + "T" + t.substring(11)
        return Regex("""(\d{2}:\d{2})(:\d{2})?(\.\d+)?""").replace(t) { m ->
            val fraction = m.groupValues[3].trimEnd('0').let { if (it == ".") "" else it }
            m.groupValues[1] + m.groupValues[2].ifEmpty { ":00" } + fraction
        }
    }
}
