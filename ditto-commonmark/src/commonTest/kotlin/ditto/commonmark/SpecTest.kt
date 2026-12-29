package ditto.commonmark

import ditto.commonmark.ext.autolink.AutolinkExtension
import ditto.commonmark.ext.autolink.AutolinkType
import ditto.commonmark.ext.footnotes.FootnotesExtension
import ditto.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import ditto.commonmark.ext.gfm.tables.TablesExtension
import ditto.commonmark.ext.task.list.items.TaskListItemsExtension
import ditto.commonmark.parser.IncludeSourceSpans
import ditto.commonmark.parser.Parser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Every example of commonmark's spec (spec.txt, 0.31.2) parses to the tree commonmark-java 0.32.0 makes of it, source
 * spans included: spec.dump holds commonmark-java's trees, which the JVM test JavaTreesTest checks it against.
 */
class SpecTest {
    @Test
    fun everySpecExampleParsesAsCommonmarkJavaParsesIt() {
        val parser = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()
        checkAgainst("spec.txt", "spec.dump") { dump(parser.parse(it)) }
    }

    /** GitHub's spec (gfm-spec.txt) and extensions.txt with dittoCODE's extensions, and extensions.txt with their options. */
    @Test
    fun extensionExamplesParseAsCommonmarkJavaParsesThem() {
        val extensions = listOf(
            TablesExtension.create(),
            StrikethroughExtension.create(),
            TaskListItemsExtension.create(),
            AutolinkExtension.create(),
            FootnotesExtension.create(),
        )
        val parser = Parser.builder().extensions(extensions).includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()
        checkAgainst("gfm-spec.txt", "gfm-spec.dump") { dump(parser.parse(it)) }
        checkAgainst("extensions.txt", "extensions.dump") { dump(parser.parse(it)) }
        val options = Parser.builder().extensions(
            listOf(
                TablesExtension.create(),
                StrikethroughExtension.builder().requireTwoTildes(true).build(),
                TaskListItemsExtension.create(),
                AutolinkExtension.builder().linkTypes(AutolinkType.URL).build(),
                FootnotesExtension.builder().inlineFootnotes(true).build(),
            ),
        ).includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()
        checkAgainst("extensions.txt", "extensions-options.dump") { dump(options.parse(it)) }
    }
}

/** The dumps of [dumpFile]: each example's tree after a line "### <number>". */
fun expectedDumps(dumpFile: String): Map<Int, String> {
    val dumps = HashMap<Int, String>()
    var number = -1
    val current = StringBuilder()
    for (line in testResource(dumpFile).split('\n')) {
        if (line.startsWith("### ")) {
            if (number >= 0) dumps[number] = current.toString()
            number = line.removePrefix("### ").toInt()
            current.clear()
        } else if (number >= 0 && line.isNotEmpty()) {
            current.append(line).append('\n')
        }
    }
    if (number >= 0) dumps[number] = current.toString()
    return dumps
}

fun checkAgainst(specFile: String, dumpFile: String, parse: (String) -> String) {
    val examples = specExamples(testResource(specFile))
    assertTrue(examples.isNotEmpty(), "examples in $specFile")
    val expected = expectedDumps(dumpFile)
    assertEquals(examples.size, expected.size, "examples in $specFile and trees in $dumpFile")
    val failed = examples.filter { parse(it.markdown) != expected[it.number] }
    if (failed.isNotEmpty()) {
        val first = failed.first()
        fail(
            "${failed.size} of ${examples.size} examples of $specFile parse differently: ${failed.joinToString { it.number.toString() }}\n" +
                "first, ${first.number} (${first.section}):\n${first.markdown}\nexpected:\n${expected[first.number]}\nwas:\n${parse(first.markdown)}",
        )
    }
}
