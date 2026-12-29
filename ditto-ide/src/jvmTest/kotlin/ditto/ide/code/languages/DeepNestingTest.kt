package ditto.ide.code.languages

import ditto.ide.yaml.YamlFolding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the program reads of a file as it opens it (fold regions, File Structure's outline) at nesting far deeper than a
 * thread's stack holds, which natively ends the program where a reader recurses once a level (IDE-131). JSON's are read
 * on a thread with a small stack, so that a reader that recurses fails here too.
 */
class DeepNestingTest {
    private fun onSmallStack(body: () -> Unit) {
        var failure: Throwable? = null
        val thread = Thread(null, { try { body() } catch (e: Throwable) { failure = e } }, "small stack", 256 * 1024)
        thread.start()
        thread.join()
        failure?.let { throw it }
    }

    private fun nested(open: String, close: String, depth: Int) = open.repeat(depth) + close.repeat(depth)

    @Test
    fun jsonFoldsEachLevel() = onSmallStack {
        val regions = JsonFolding.regions(nested("[\n", "]\n", DEEP))
        assertEquals(DEEP, regions.size)
        // Innermost first, as each closes; the outermost holds the text.
        assertEquals(2 * (DEEP - 1), regions.first().start)
        assertEquals(0, regions.last().start)
        assertEquals("[ 1 element ]", regions.last().placeholder)
        val objects = JsonFolding.regions(nested("{\"a\":\n", "}\n", DEEP))
        assertEquals(DEEP, objects.size)
        assertEquals("{ 1 key }", objects.last().placeholder)
    }

    @Test
    fun jsonFoldingTracksLinesAcrossCommentsStringsAndEof() {
        // Single-line collections followed by a newline must not fold; multiline ones must.
        assertEquals(emptyList(), JsonFolding.regions("{}\n"))
        assertEquals(emptyList(), JsonFolding.regions("[1, 2]\n"))
        val sample = """
            // one
            // two
            {
              /* multi
                 line */
              "a": "line1\
            line2",
              "b": [1, 2],
              "c": [
                3
              ]
            }
        """.trimIndent()
        val regions = JsonFolding.regions(sample)
        assertEquals(listOf("//...", "/*...*/", "[ 1 element ]", "{ 3 keys }"), regions.map { it.placeholder })
        assertTrue(regions.all { it.start in 0..sample.length && it.end in it.start..sample.length })
        // Truncated string ending in a trailing backslash at EOF must stay within bounds.
        val truncated = "{\n  \"a\": \"\\"
        val truncatedRegions = JsonFolding.regions(truncated)
        assertEquals(1, truncatedRegions.size)
        assertEquals(0, truncatedRegions[0].start)
        assertEquals(truncated.length, truncatedRegions[0].end)
    }

    @Test
    fun jsonOutlinesEachLevel() = onSmallStack {
        var nodes = DataOutlines.json(nested("{\"a\":\n", "}\n", DEEP))
        var depth = 0
        while (nodes.isNotEmpty()) {
            assertEquals(listOf("a"), nodes.map { it.name })
            depth++
            nodes = nodes[0].children
        }
        // A key at each level, the innermost holding an empty object.
        assertEquals(DEEP, depth)
    }

    /** YAML's parser recurses as IntelliJ's does, so it reads only so deep (YamlParser.MAX_NESTING), on a thread's usual stack. */
    @Test
    fun yamlNestedPastWhatItsParserReadsHasNoFolds() {
        assertEquals(emptyList(), YamlFolding.regions(nested("[\n", "]\n", DEEP)))
    }

    @Test
    fun yamlFoldsNestingFilesHave() {
        assertTrue(YamlFolding.regions(nested("[\n", "]\n", 100)).size >= 99)
    }

    @Test
    fun tomlNestedPastWhatIsReadSaysSo() = checkDeepToml(DEEP)

    private companion object {
        const val DEEP = 100_000
    }
}
