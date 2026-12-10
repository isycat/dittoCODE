package ditto.ide.code

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.code.languages.KotlinLanguage
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Kotlin's soft keywords (modifiers, `import`, `constructor`, `by`, accessors and the like) are keywords where IntelliJ
 * paints them as keywords and names elsewhere: the words IntelliJ's lexer reads as identifiers and its editor paints in
 * the keyword colour, under isycat, against those dittoCODE's lexer marks as soft keywords.
 */
class KotlinSoftKeywordsTest {
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance")

    @Test
    fun softKeywordsAreKeywordsWhereIntelliJPaintsThem() {
        val dump = Json.parseToJsonElement(GZIPInputStream(Files.newInputStream(corpus.resolve("intellij-isycat.json.gz"))).use { it.readAllBytes().decodeToString() }).jsonObject
        for (file in listOf("SoftKeywords.kt", "CodeActions.kt")) {
            val entry = dump[file]!!.jsonObject
            val text = corpus.resolve(file).readText().replace("\r\n", "\n")
            val painted = entry["painted"]!!.jsonArray.map { it as JsonArray }
            fun paintedAt(offset: Int): JsonObject = painted.last { it[0].jsonPrimitive.int <= offset }[2].jsonObject
            val keywordColour = "#BA7ACC"
            val theirs = entry["lexer"]!!.jsonArray.map { it as JsonArray }
                .filter { it[3].jsonPrimitive.content == "IDENTIFIER" && paintedAt(it[0].jsonPrimitive.int)["fg"]?.jsonPrimitive?.content == keywordColour }
                .map { val s = it[0].jsonPrimitive.int; "${text.substring(s, it[1].jsonPrimitive.int)}@$s" }
            val ours = ArrayList<String>()
            var offset = 0
            var state = KotlinLanguage.lexer().start
            for (line in text.split('\n')) {
                val tokens = LineTokens()
                state = KotlinLanguage.lexer().line(line, state, tokens)
                val t = tokens.toArray()
                for (i in t.indices step 3) if (t[i + 2] == KotlinLanguage.SOFT_KEYWORD.id) ours += "${line.substring(t[i], t[i + 1])}@${offset + t[i]}"
                offset += line.length + 1
            }
            assertEquals(theirs.joinToString("\n"), ours.joinToString("\n"), file)
        }
    }
}
