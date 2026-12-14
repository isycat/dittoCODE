package ditto.ide.markdown.intellij

import ditto.ide.markdown.Fixtures

import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import ditto.ide.code.TextBuffer
import java.nio.file.Path
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** IntelliJ-style Markdown colouring: parsing only around a change gives the same spans as parsing the whole text. */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class IntelliJMarkdownTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources")

    private fun dump(spans: List<IntelliJMarkdown.Span>): String = spans.joinToString("\n") { "${it.start}-${it.end} ${it.key.name}" }

    @Test
    fun parsingAroundAChangeIsParsingTheWhole() {
        val random = kotlin.random.Random(5)
        val pieces = listOf("a", " ", "\n", "\n\n", "```", "~~~", "- ", "1. ", "# ", "> ", "|", "===", "---", "    ", "*", "**", "`", "[x]", "<div>", "[a]: x", "\n---\n", "[link](x)", ": ")
        for (name in listOf("markdown/sample.md", "conformance/editor.md")) {
            val buffer = TextBuffer(Fixtures.of(resources, name).readText().replace("\r\n", "\n"))
            val lexer = IntelliJMarkdownLexer(buffer)
            lexer.start
            repeat(300) { step ->
                val at = random.nextInt(buffer.length + 1)
                val to = (at + random.nextInt(0, 12)).coerceAtMost(buffer.length)
                buffer.replace(buffer.placeOf(at), buffer.placeOf(to), if (random.nextInt(3) == 0) "" else pieces.random(random))
                lexer.start
                assertEquals(dump(IntelliJMarkdown.spans(buffer.text)), dump(lexer.spans), "after change $step in $name")
                // Line by line, as the highlighter reads it: the same as a lexer that parsed the text afresh.
                val fresh = IntelliJMarkdownLexer(buffer)
                fun lines(lexer: IntelliJMarkdownLexer): List<String> {
                    var state = lexer.start
                    return (0 until buffer.lineCount).map { line ->
                        val out = ditto.ide.code.LineTokens()
                        state = lexer.line(buffer.line(line), state, out)
                        out.toArray().joinToString(",") + "|" + state
                    }
                }
                assertEquals(lines(fresh), lines(lexer), "lines after change $step in $name")
            }
            println("$name: the whole parsed ${lexer.wholeParses} times in 301")
            assertTrue(lexer.wholeParses < 100, "mostly parsed only around the change")
        }
    }

    @Test
    fun foldingInPartsFindsTheRegionsOfTheWhole() {
        val sample = resources.resolve("markdown/sample.md").readText().replace("\r\n", "\n")
        val folding = listOf("FoldingEdges.md", "FoldingEnd-fence.md", "FoldingEnd-list.md", "FoldingEnd-one.md", "FoldingEnd-two.md", "FoldingFront.md")
            .map { Fixtures.editor.resolve("conformance/$it").readText().replace("\r\n", "\n") }
        val tricky = "```\ncode\n\n# Not a heading\n```\n\n- one\n\n  # in an item\n\n- two\n\nAfter\n\n<!-- TOC -->\n\n- [a](#a)\n\n<!-- TOC -->\n\n<pre>\n\nx\n</pre>\n\n[a]: http://x/a/long/address\n\nSee [a] and [b](http://long/address/here).\n\n> # quoted\n>\n> text\n\n## Two\n\nText\n\n### Three\n\nSetext\n===\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n"
        fun dump(regions: List<ditto.ide.code.FoldRegion>) = regions.sortedWith(compareBy({ it.start }, { it.end })).joinToString("\n")
        // Where a reading in parts could go another way than the whole: lines of spaces, front matter with blank lines,
        // definition lists, mermaid fences, a fence the parser does not open, a no-break space line, a fence past the forced cut.
        val edges = "---\na: 1\nb: 2\n\nc: 3\n---\n\n# A\n\npara\n   \n# B\n\nx\n\nTerm\n\n: def\n  more\n\nTerm\n: one\n\n: two\nmore\n\n" +
            "::: mermaid\ngraph\n\nnode\n# x\n:::\n\n~~~ a`b\ntext\n\n~~~\ncode\n\n# not\n~~~\n\nTitle\n\u00a0\nmore\n===\n\n```\n" + "line\n\n".repeat(60) + "# in the fence\n```\n\n# After\n"
        val texts = listOf(edges, edges.repeat(5)) + folding + listOf(sample, (sample + "\n\n" + tricky).repeat(8), (tricky + folding.joinToString("\n\n")).repeat(6))
        for ((n, start) in texts.withIndex()) {
            val buffer = TextBuffer(start)
            val random = kotlin.random.Random(n)
            val pieces = listOf("a", "\n\n", "```", "- ", "# ", "## ", "> ", "    ", "<!-- TOC -->", "\n---\n", "\n===\n")
            for (step in 0..30) {
                val text = buffer.text
                assertEquals(dump(IntelliJMarkdownFolding.regions(text, 0)), dump(IntelliJMarkdownFolding.regions(ditto.ide.code.LinesText(buffer.snapshot(), buffer.length), 20, forced = 50)), "text $n after change $step")
                val at = random.nextInt(buffer.length + 1)
                buffer.replace(buffer.placeOf(at), buffer.placeOf((at + random.nextInt(0, 8)).coerceAtMost(buffer.length)), pieces.random(random))
            }
        }
    }
}
