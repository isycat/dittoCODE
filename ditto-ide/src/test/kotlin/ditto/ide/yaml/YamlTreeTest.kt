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
import kotlin.test.assertNull

/** The YAML tree kept in arrays: each node's neighbours, parent and children agree, and its tokens are each held once. */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class YamlTreeTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/test/resources/conformance")

    @Test
    fun everyNodeAgreesWithItsNeighboursAndParent() {
        val suite = GZIPInputStream(resources.resolve("prettier-yaml/yaml-test-suite.json.gz").toFile().inputStream()).readBytes().decodeToString()
        val inputs = (Json.parseToJsonElement(suite) as JsonObject).map { (name, case) -> name to ((case as JsonObject)["input"] as JsonPrimitive).content } +
            listOf("FoldingEdges.yaml", "FoldingEdges2.yaml", "Tree.yaml").map { it to resources.resolve(it).toFile().readText().replace("\r\n", "\n") }
        for ((name, text) in inputs) {
            val root = YamlParser(YamlBuilder(text)).parse()
            assertNull(root.parent, name)
            val leaves = ArrayList<YamlNode>()
            fun visit(node: YamlNode) {
                val children = node.children
                assertEquals(children.firstOrNull(), node.first, name)
                assertEquals(children.lastOrNull(), node.last, name)
                for ((i, child) in children.withIndex()) {
                    assertEquals(node, child.parent, name)
                    assertEquals(children.getOrNull(i - 1), child.prev, "$name: before $child")
                    assertEquals(children.getOrNull(i + 1), child.next, "$name: after $child")
                    if (child.token) leaves += child else visit(child)
                }
            }
            visit(root)
            // The tokens, in order, cover the text from its start to its end, each once.
            var at = 0
            for (leaf in leaves) {
                assertEquals(at, leaf.start, name)
                at = leaf.end
            }
            assertEquals(text.length, at, name)
            leaves.drop(1).forEachIndexed { i, leaf -> assertEquals(leaves[i], leaf.prevLeaf(), name) }
        }
    }

    @Test
    fun foldingReadsATextWhereItLiesAsItReadsAString() {
        val suite = GZIPInputStream(resources.resolve("prettier-yaml/yaml-test-suite.json.gz").toFile().inputStream()).readBytes().decodeToString()
        for ((name, case) in Json.parseToJsonElement(suite) as JsonObject) {
            val text = ((case as JsonObject)["input"] as JsonPrimitive).content
            assertEquals(YamlFolding.regions(text), YamlFolding.regions(ditto.ide.code.LinesText(text.split('\n'), text.length)), name)
        }
    }
}
