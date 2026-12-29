package ditto.ide.code.languages

import ditto.ide.yaml.YamlFolding
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What the program reads of a file as it opens it (fold regions, File Structure's outline) at nesting far deeper than a
 * thread's stack holds, on Kotlin/Native, where a stack that runs out ends the program (IDE-131: the installed program
 * ended opening a 100 000-deep JSON or YAML file). The JVM's tests check the same on a small stack.
 */
class DeepNestingNativeTest {
    private fun nested(open: String, close: String, depth: Int) = open.repeat(depth) + close.repeat(depth)

    @Test
    fun jsonFoldsAndOutlinesEachLevel() {
        assertEquals(DEEP, JsonFolding.regions(nested("[\n", "]\n", DEEP)).size)
        var nodes = DataOutlines.json(nested("{\"a\":\n", "}\n", DEEP))
        var depth = 0
        while (nodes.isNotEmpty()) {
            depth++
            nodes = nodes[0].children
        }
        assertEquals(DEEP, depth)
    }

    @Test
    fun yamlNestedPastWhatItsParserReadsHasNoFolds() {
        assertEquals(emptyList(), YamlFolding.regions(nested("[\n", "]\n", DEEP)))
        assertEquals(emptyList(), YamlFolding.regions(nested("[", "]", DEEP)))
    }

    @Test
    fun tomlNestedPastWhatIsReadSaysSo() = checkDeepToml(DEEP)

    private companion object {
        const val DEEP = 100_000
    }
}
