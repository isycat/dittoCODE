package ditto.ide.markdown

import ditto.commonmark.node.Node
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
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources")

    /** The blocks as read: each node's kind, where it stands now, and its text. */
    private fun dump(nodes: List<Pair<Node, Int>>): String = buildString {
        fun visit(node: Node, shift: Int, depth: Int) {
            append("  ".repeat(depth)).append(node.javaClass.simpleName)
            val from = startOf(node)
            val to = endOf(node)
            if (from != null && to != null) append(' ').append(from + shift).append('-').append(to + shift)
            if (node is ditto.commonmark.node.Text) append(" '").append(node.literal).append('\'')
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
        // No paragraph but one of millions of characters is long in the program: here all are, too.
        for (long in listOf(LiveState.LONG_PARAGRAPH, 0)) for (name in listOf("markdown/sample.md", "conformance/editor.md", "defined")) {
            val choices = if (name == "defined") pieces + listOf("[a]", "]:", ":") else pieces
            val start = if (name == "defined") defined else Fixtures.of(resources, name).readText().replace("\r\n", "\n").let { if (name.contains("sample")) it.substringBefore("Text with a footnote") else it }
            val editor = ditto.ide.code.CodeEditor(start, ditto.ide.markdown.MarkdownLanguage)
            val state = LiveState(editor, longParagraph = long)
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

    @Test
    fun aPictureInBase64IsNotReadAgainForTypingBesideIt() {
        val editor = ditto.ide.code.CodeEditor("Above.\n\n![](data:image/png;base64,${"iVBORw0K+/".repeat(20_000)})\n\nBelow.\n", ditto.ide.markdown.MarkdownLanguage)
        val state = LiveState(editor)
        state.open()
        val picture = state.reparse()[1].node
        for (beside in listOf("Above", "Below")) {
            val at = editor.buffer.placeOf(editor.text.indexOf(beside))
            editor.buffer.replace(at, at, "Typed ")
            assertTrue(state.reparse()[1].node === picture, "typed in $beside")
        }
        assertEquals(1, state.wholeReadings)
    }

    /** [actual] is [expected], told by the first line where they part, with what stands around it. */
    private fun assertSameReading(expected: String, actual: String, message: String = "") {
        if (expected == actual) return
        val e = expected.lines()
        val a = actual.lines()
        val at = e.indices.firstOrNull { it >= a.size || e[it] != a[it] } ?: e.size
        fun around(lines: List<String>) = lines.subList(maxOf(0, at - 6), minOf(lines.size, at + 6)).joinToString("\n")
        kotlin.test.fail("$message: read differently at line $at\n-- whole:\n${around(e)}\n-- in parts:\n${around(a)}")
    }

    /** A text read in parts, every part read: [state]'s blocks once none is left to read. */
    private fun everyPart(state: LiveState): List<TopEntry> {
        var entries = state.reparse()
        while (entries.any { it.node is Pending }) {
            state.expandAround(0, entries.size)
            entries = state.reparse()
        }
        return entries
    }

    @Test
    fun aHugeTextReadInPartsIsReadAsTheWhole() {
        val sample = resources.resolve("markdown/sample.md").readText().replace("\r\n", "\n").substringBefore("Text with a footnote")
        val tricky = "```\ncode\n\nNot a heading\n```\n\n- one\n\n- two\n\nAfter\n\n<!--\n\nhidden\n-->\n\n<pre>\n\nx\n</pre>\n\n1. first\n\n2. second\n\n    indented\n\n[a]: http://x\n\nSee [a].\n\n<div>\n```\n</div>\n\nAfter the div\n\n- item\n\n  ```\n  in the item\n\n# Heading ends the item\n\nText\n\n```\nreal fence\n\n# not a heading\n```\n\n```\n[f]: /fenced\n```\n[b]: http://b\n\n# H\n[c]: http://c\n\n> [d]: http://d\n\nSee [b], [c], [d], [f].\n\n<span>\n\n#tag\n[e]: /e\n\n"
        val start = (sample + "\n\n" + tricky).repeat(12)
        val editor = ditto.ide.code.CodeEditor(start, ditto.ide.markdown.MarkdownLanguage)
        val state = LiveState(editor, partsPast = 0, partLines = 20, keep = 40)
        state.open()
        val parts = state.reparse().size
        assertTrue(parts > 10, "read in $parts parts")
        val whole = { topBlocks(Markdown.parse(editor.text)).filter { it !is Footnotes }.map { it to 0 } }
        assertSameReading(dump(whole()), dump(everyPart(state).map { it.node to it.shift }), "as opened")
        // Changes then, some in parts read and some in parts not read yet.
        val random = kotlin.random.Random(5)
        val pieces = listOf("a", "\n\n", "```", "- ", "# ", "> ", "    ", "<!--", "-->", "\n---\n")
        repeat(60) { step ->
            val buffer = editor.buffer
            val at = random.nextInt(buffer.length + 1)
            buffer.replace(buffer.placeOf(at), buffer.placeOf((at + random.nextInt(0, 8)).coerceAtMost(buffer.length)), pieces.random(random))
            // The view moved somewhere: parts read there, those far from it let go of again.
            state.reparse().size.let { size -> random.nextInt(size).let { first -> state.expandAround(first, first + 5) } }
            state.reparse()
            assertSameReading(dump(whole()), dump(everyPart(state).map { it.node to it.shift }), "after change $step")
        }
    }

    @Test
    fun partsFarFromTheViewAreLetGoOf() {
        val text = (0 until 6_000).joinToString("\n\n") { "Paragraph $it with *some* text." }
        val editor = ditto.ide.code.CodeEditor(text, ditto.ide.markdown.MarkdownLanguage)
        val state = LiveState(editor, partsPast = 0, partLines = 20)
        state.open()
        val parts = state.reparse().size
        state.expandAround(0, 2)
        val near = state.reparse().count { it.node !is Pending }
        assertTrue(near in 1 until 200, "read near the view only: $near blocks")
        // Read through to the end, a window at a time: what is far behind is let go of again.
        var i = 0
        while (i < state.reparse().size) {
            state.expandAround(i, i + 20)
            i += 20
        }
        val held = state.reparse().count { it.node !is Pending }
        assertTrue(held <= LiveState.KEPT + 100, "at most about ${LiveState.KEPT} blocks held: $held of 6000, $parts parts")
    }
}
