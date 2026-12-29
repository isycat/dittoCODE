package ditto.ide.textmate

import ditto.ide.code.VsCodeThemes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * A bundled grammar read by our TextMate engine against VS Code's own (vscode-textmate and Oniguruma, run by node:
 * src/test/node/vscode-scopes.js), every character's scopes compared. VS Code's answer is kept in
 * `conformance/vscode/<file>.scopes.json.gz`; the script writes it anew.
 */
class VsCodeScopesTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance")

    private fun compare(name: String, language: String) {
        val expected = Json.parseToJsonElement(GZIPInputStream(Files.newInputStream(corpus.resolve("vscode/$name.scopes.json.gz"))).use { it.readAllBytes().decodeToString() }).jsonObject
        val grammars = Grammars.load(listOf(Grammars.bundled()))
        val registry = grammars.registry(VsCodeThemes.bundled("Dark 2026")!!.textMateTheme())
        val grammar = grammars.grammar(registry, language)!!
        val lines = corpus.resolve(name).readText().replace("\r\n", "\n").split('\n')
        var state: StateStack? = null
        val ours = HashMap<Pair<Int, Int>, String>()
        for ((l, line) in lines.withIndex()) {
            val read = grammar.tokenizeLineScopes(line, state)
            state = read.state
            for ((i, token) in read.tokens.withIndex()) {
                val end = if (i + 1 < read.tokens.size) read.tokens[i + 1].first else line.length
                for (c in token.first until minOf(end, line.length)) ours[l to c] = token.second?.scopeNames().orEmpty().joinToString(" ")
            }
        }
        val differences = ArrayList<String>()
        var compared = 0
        for (token in expected["tokens"]!!.jsonArray) {
            val a = token as JsonArray
            val l = a[0].jsonPrimitive.int
            val want = a[3].jsonPrimitive.content
            for (c in a[1].jsonPrimitive.int until a[2].jsonPrimitive.int) {
                compared++
                if (ours[l to c] != want && differences.size < 20) differences += "$name:${l + 1}:${c + 1} VS Code '$want', ours '${ours[l to c]}'"
            }
        }
        println("$name ($language): $compared characters compared, ${differences.size} differ")
        assertEquals(emptyList(), differences)
    }

    @Test
    fun tomlReadsAsVsCodeReadsItThroughTaplosGrammar() = compare("sample.toml", "toml")

    /** Taplo's own expression for a key tried every way of cutting words without a `=` after them: this took minutes. */
    @Test
    fun aTomlStringOfManyWordsIsReadAtOnce() {
        val grammars = Grammars.load(listOf(Grammars.bundled()))
        val grammar = grammars.grammar(grammars.registry(VsCodeThemes.bundled("Dark 2026")!!.textMateTheme()), "toml")!!
        val lines = listOf(
            """coroutines = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-core", version.ref = "kotlin" }""",
            """description = { text = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty twenty-one twenty-two twenty-three twenty-four" }""",
            "[a-table-header-of-a-good-many-words-that-is-not-closed-yet",
            "[[a.table.header.of.a.good.many.words.that.is.not.closed.yet.and.goes.on.for.some.more.words.still",
        )
        val time = measureTime { for (line in lines) grammar.tokenizeLineScopes(line, null) }
        assertTrue(time < 2.seconds, "$time")
    }
}
