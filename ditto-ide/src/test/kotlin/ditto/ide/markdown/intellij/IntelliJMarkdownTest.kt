package ditto.ide.markdown.intellij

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
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/test/resources")

    private fun dump(spans: List<IntelliJMarkdown.Span>): String = spans.joinToString("\n") { "${it.start}-${it.end} ${it.key.name}" }

    @Test
    fun parsingAroundAChangeIsParsingTheWhole() {
        val random = kotlin.random.Random(5)
        val pieces = listOf("a", " ", "\n", "\n\n", "```", "~~~", "- ", "1. ", "# ", "> ", "|", "===", "---", "    ", "*", "**", "`", "[x]", "<div>", "[a]: x", "\n---\n", "[link](x)", ": ")
        for (name in listOf("markdown/sample.md", "conformance/editor.md")) {
            val buffer = TextBuffer(resources.resolve(name).readText().replace("\r\n", "\n"))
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
}
