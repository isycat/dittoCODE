package ditto.ide.markdown

import org.commonmark.node.Node
import java.nio.file.Path
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Where rendered Markdown's characters stand in its source, and back. */
class SourceMapTest {
    @Test
    fun escapesHideTheirBackslashAndEntitiesStandWhole() {
        val source = "an \\* and &amp; x"
        val map = SourceMap()
        map.addText(0, "an * and & x", source, 0, source.length)
        // "an " one for one, the backslash hidden, "* and " one for one, "&amp;" as "&", " x".
        assertEquals(3, map.toDisplay(3), "the hidden backslash shows where the mark does")
        assertEquals(3, map.toDisplay(4))
        assertEquals(5, map.toSource(4))
        assertEquals(10, map.toSource(9, after = false))
        assertEquals(15, map.toSource(10))
        assertEquals(10, map.toDisplay(15))
        assertEquals(12, map.length)
    }

    @Test
    fun anEscapedBackslashHidesTheFirstAndShowsTheSecond() {
        // Source `a\\b` reads as `a\b`.
        val source = "a\\\\b"
        val map = SourceMap()
        map.addText(0, "a\\b", source, 0, source.length)
        assertEquals(3, map.toSource(2), "after the shown backslash: after both in the source")
        assertEquals(4, map.toSource(3))
        val end = "foo\\\\"
        val ends = SourceMap()
        ends.addText(0, "foo\\", end, 0, end.length)
        assertEquals(5, ends.sourceEnd)
    }

    @Test
    fun hiddenMarkupIsCrossedByWhichSideIsAsked() {
        // "a **b** c" rendered "a b c": the stars hidden.
        val map = SourceMap()
        map.add(0, 2, 0, 2)
        map.add(2, 1, 4, 1)
        map.add(3, 2, 7, 2)
        assertEquals(2, map.toSource(2, after = false), "before the stars")
        assertEquals(4, map.toSource(2, after = true), "after them")
        assertEquals(2, map.toDisplay(3), "a place inside the stars shows where they are")
        assertEquals(3, map.toDisplay(6))
        assertEquals(4, map.toDisplay(8))
    }

    @Test
    fun aTasksBoxAndALinesEndingSpacesAreHidden() {
        val source = "[ ] task"
        val map = SourceMap()
        map.addText(0, "task", source, 0, source.length)
        assertEquals(4, map.toSource(0))
        assertEquals(8, map.toSource(4))
        val trailing = "entity.  "
        val ends = SourceMap()
        ends.addText(0, "entity.", trailing, 0, trailing.length)
        assertEquals(7, ends.toSource(7))
        assertEquals(7, ends.length)
        // A ticked box's x is not the x the text begins with.
        val ticked = SourceMap()
        ticked.addText(0, "xylophone", "[x] xylophone", 0, 13)
        assertEquals(4, ticked.toSource(0, after = true))
        assertEquals(0, ticked.toDisplay(4))
    }
}

/** Reading only the blocks a change reaches gives what reading the whole text gives. */
class LiveReadingTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/test/resources")

    /** The blocks as read: each node's kind, where it stands now, and its text. */
    private fun dump(nodes: List<Pair<Node, Int>>): String = buildString {
        fun visit(node: Node, shift: Int, depth: Int) {
            append("  ".repeat(depth)).append(node.javaClass.simpleName)
            val from = startOf(node)
            val to = endOf(node)
            if (from != null && to != null) append(' ').append(from + shift).append('-').append(to + shift)
            if (node is org.commonmark.node.Text) append(" '").append(node.literal).append('\'')
            append('\n')
            var child = node.firstChild
            while (child != null) {
                visit(child, shift, depth + 1)
                child = child.next
            }
        }
        for ((node, shift) in nodes) visit(node, shift, 0)
    }

    @Test
    fun readingAroundAChangeIsReadingTheWhole() {
        val random = kotlin.random.Random(11)
        val pieces = listOf("a", " ", "\n", "\n\n", "```", "- ", "1. ", "# ", "> ", "|", "===", "    ", "*", "`", "[x]", "<div>", "\n---\n", "[link](x)", "\"Quote\"\n")
        val defined = "[a]: http://x\n\n\"Quote\"\n\nSee [a] and [b].\n\n> [b]: http://y\n\nhello\n"
        for (name in listOf("markdown/sample.md", "../../../../docs/editor.md", "defined")) {
            val choices = if (name == "defined") pieces + listOf("[a]", "]:", ":") else pieces
            val start = if (name == "defined") defined else resources.resolve(name).readText().replace("\r\n", "\n").let { if (name.contains("sample")) it.substringBefore("Text with a footnote") else it }
            val editor = ditto.ide.code.CodeEditor(start, ditto.ide.code.languages.MarkdownLanguage)
            val state = LiveState(editor)
            state.open()
            state.reparse()
            repeat(300) { step ->
                val buffer = editor.buffer
                val at = random.nextInt(buffer.length + 1)
                val to = (at + random.nextInt(0, 12)).coerceAtMost(buffer.length)
                buffer.replace(buffer.placeOf(at), buffer.placeOf(to), if (random.nextInt(3) == 0) "" else choices.random(random))
                val kept = state.reparse()
                val whole = topBlocks(Markdown.parse(editor.text)).map { it to 0 }
                assertEquals(dump(whole), dump(kept.map { it.node to it.shift }), "after change $step in $name")
            }
            println("$name: the whole read again ${state.wholeReadings} times in 300 changes")
            if (name != "defined") assertTrue(state.wholeReadings < 150, "mostly read only around the change: ${state.wholeReadings} of 300 read whole")
        }
    }
}
