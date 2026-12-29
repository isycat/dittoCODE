package ditto.ide.yaml

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A YAML text read in parts side by side (YamlParts) folds as it does read whole, wherever its cuts stand. */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class YamlPartsTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance")

    /** Each text read whole and in parts cut at every child the cuts allow; returns how many read in parts. */
    private var refused = 0

    private fun check(inputs: List<Pair<String, String>>): Int {
        var read = 0
        for ((name, text) in inputs) {
            // Text the lexer's own assertions refuse (malformed, generated) has no regions to compare with.
            val whole = runCatching { YamlFolding.regions(text, 4096, parts = 0) }.getOrElse { refused++; continue }
            for (parts in listOf(2, 3, 1000)) {
                val cuts = YamlParts.cuts(text, parts, 1) ?: continue
                val inParts = YamlFolding.inParts(text, cuts, {}, 4096) ?: continue
                read++
                same(whole, inParts, "$name in parts at ${cuts.at.toList()}")
                // Read from a buffer's lines too (which hold no carriage returns).
                if ('\r' in text) continue
                val lines = ditto.ide.code.LinesText(ditto.ide.code.TextBuffer(text).snapshot(), text.length)
                same(whole, YamlFolding.inParts(lines, cuts, {}, 4096), "$name from lines, in parts at ${cuts.at.toList()}")
            }
        }
        return read
    }

    /** The first region where [parts] differs from [whole], named. */
    private fun same(whole: List<ditto.ide.code.FoldRegion>, parts: List<ditto.ide.code.FoldRegion>?, name: String) {
        if (whole == parts) return
        val at = (0 until maxOf(whole.size, parts?.size ?: 0)).first { whole.getOrNull(it) != parts?.getOrNull(it) }
        kotlin.test.fail("$name: ${whole.size} regions, ${parts?.size} in parts; region $at: ${whole.getOrNull(at)} != ${parts?.getOrNull(at)}")
    }

    @Test
    fun theTestSuiteFoldsAsWhole() {
        val suite = GZIPInputStream(resources.resolve("prettier-yaml/yaml-test-suite.json.gz").toFile().inputStream()).readBytes().decodeToString()
        val inputs = (Json.parseToJsonElement(suite) as JsonObject).map { (name, case) -> name to ((case as JsonObject)["input"] as JsonPrimitive).content } +
            listOf("FoldingEdges.yaml", "FoldingEdges2.yaml", "Tree.yaml").map { it to resources.resolve(it).toFile().readText().replace("\r\n", "\n") }
        val read = check(inputs)
        println("YAML test suite: ${inputs.size} inputs, $read read in parts")
        assertTrue(read > 50, "too few inputs read in parts: $read")
    }

    @Test
    fun generatedTextsFoldAsWhole() {
        val random = kotlin.random.Random(40)
        val inputs = (0 until 2000).map { "generated $it" to generated(random) }
        val read = check(inputs)
        println("generated: ${inputs.size} inputs, $read read in parts, $refused refused by the lexer")
        assertTrue(refused < 200, "the lexer refused $refused")
        assertTrue(read > 300, "too few inputs read in parts: $read")
    }

    @Test
    fun aBigCollectionIsReadInParts() {
        val text = buildString {
            append("# a list\nitems:\n")
            repeat(20_000) { append("  - id: $it\n    name: \"n $it\"\n    position:\n      x: $it\n      y: 1\n") }
            append("tail:\n  a: 1\n")
        }
        val cuts = YamlParts.cuts(text, 8, 1 shl 16)!!
        assertTrue(cuts.at.size >= 8, "cuts: ${cuts.at.toList()}")
        val whole = YamlFolding.regions(text, 4096, parts = 0)
        same(whole, YamlFolding.inParts(text, cuts, {}, 4096), "items")
        same(whole, YamlFolding.regions(text, 4096, 8, 1 shl 16), "items, as the folding reads it")
        assertEquals("items: <20000 items>", whole.first { it.start == text.indexOf("items:") }.placeholder)
        // Repeated fold placeholders across parallel parts share a single String instance in Folds to keep large-file memory low.
        val buffer = ditto.ide.code.TextBuffer(text)
        val folds = ditto.ide.code.Folds(buffer)
        folds.update(folds.found(text, YamlFolding.regions(text, 4096, 8, 1 shl 16)))
        val distinctRefs = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<String, Boolean>())
        for (fold in folds.all) distinctRefs += fold.placeholder
        assertTrue(folds.all.size >= 40_000, "expected >=40k folds, got ${folds.all.size}")
        assertTrue(distinctRefs.size <= 10, "expected repeated placeholders to share String refs, got ${distinctRefs.size} distinct instances across ${folds.all.size} folds")
    }

    @Test
    fun aBlockScalarBeforeAndPlainItemsStillCut() {
        // The lexer keeps a block scalar's kind and a key's return state after them: no matter where it reads on.
        val text = buildString {
            append("note: |\n  a block\n  of text\nlist:\n")
            repeat(2000) { append("  - 1.2.$it\n  - &a$it v$it\n  - id: $it\n    tags: [x, y]\n") }
        }
        val cuts = YamlParts.cuts(text, 4, 1 shl 10)!!
        same(YamlFolding.regions(text, 4096, parts = 0), YamlFolding.inParts(text, cuts, {}, 4096), "block scalar before")
    }

    /** A text of the kinds that make cutting hard: nested lists and maps, block scalars, flow and quoted text across lines, comments, documents. */
    private fun generated(random: kotlin.random.Random): String = buildString {
        val newline = if (random.nextInt(10) == 0) "\r\n" else "\n"
        fun line(indent: Int, s: String) { append(" ".repeat(indent)).append(s).append(newline) }
        fun scalar(indent: Int): String = when (random.nextInt(12)) {
            0 -> "|$newline" + (0 until random.nextInt(1, 4)).joinToString("") { " ".repeat(indent + 2) + "- not an item $it$newline" }.trimEnd('\n', '\r')
            1 -> ">-$newline" + " ".repeat(indent + 2) + "folded: text$newline" + " ".repeat(indent + 2) + "more"
            2 -> "\"quoted$newline" + " ".repeat(random.nextInt(0, indent + 3)) + "- across: lines\""
            3 -> "[a, b,$newline" + " ".repeat(random.nextInt(0, indent + 3)) + "- c, d]"
            4 -> "{k: v,$newline" + " ".repeat(random.nextInt(0, indent + 3)) + "k2: v2}"
            5 -> "plain$newline" + " ".repeat(indent + 2) + "continued"
            6 -> "&anchor value"
            7 -> "*anchor"
            8 -> "!tag value # comment"
            9 -> "'single$newline" + " ".repeat(random.nextInt(0, indent + 3)) + "key: x'"
            else -> "v${random.nextInt(100)}"
        }
        fun node(indent: Int, depth: Int) {
            val seq = random.nextBoolean()
            repeat(random.nextInt(2, 7)) { i ->
                when (random.nextInt(14)) {
                    0 -> line(random.nextInt(0, indent + 3), "# comment $i")
                    1 -> append(newline)
                    2 -> if (indent == 0 && random.nextInt(4) == 0) line(0, "---")
                    3 -> line(indent, "? complex key")
                    else -> {}
                }
                val head = if (seq) "-" else "k$i:"
                if (depth < 3 && random.nextInt(3) > 0) {
                    line(indent, head)
                    // A compact list under a key, at the key's indent, now and then.
                    node(if (!seq && random.nextInt(5) == 0) indent else indent + 2, depth + 1)
                } else {
                    line(indent, "$head ${scalar(indent)}")
                }
            }
        }
        if (random.nextInt(3) == 0) line(0, "%YAML 1.2")
        if (random.nextInt(2) == 0) line(0, "---")
        node(0, 0)
        if (random.nextInt(4) == 0) line(0, "...")
    }
}
