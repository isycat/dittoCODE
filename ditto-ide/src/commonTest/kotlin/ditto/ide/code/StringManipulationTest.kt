package ditto.ide.code

import ditto.ide.installTestLanguages
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * Each family of string manipulation, on texts with several selections: written with `‸` for each caret and `«` `»`
 * round each selection (the caret at the `»`), before and after, and each one undo step.
 */
class StringManipulationTest {
    init {
        installTestLanguages()
    }

    private fun editor(marked: String): CodeEditor {
        val selections = ArrayList<Selection>()
        val text = StringBuilder()
        var anchor: Place? = null
        var line = 0
        var column = 0
        for (c in marked) {
            when (c) {
                '‸' -> selections += Selection(Place(line, column))
                '«' -> anchor = Place(line, column)
                '»' -> selections += Selection(anchor!!, Place(line, column))
                else -> {
                    text.append(c)
                    if (c == '\n') { line++; column = 0 } else column++
                }
            }
        }
        return CodeEditor(text.toString(), Language.PLAIN).also { it.select(selections) }
    }

    private fun marked(editor: CodeEditor): String {
        val out = StringBuilder()
        val buffer = editor.buffer
        for (line in 0 until buffer.lineCount) {
            if (line > 0) out.append('\n')
            val text = buffer.line(line)
            for (column in 0..text.length) {
                for (s in editor.selections) {
                    if (s.empty && s.caret == Place(line, column)) out.append('‸')
                    else if (!s.empty && s.start == Place(line, column)) out.append('«')
                    else if (!s.empty && s.end == Place(line, column)) out.append('»')
                }
                if (column < text.length) out.append(text[column])
            }
        }
        return out.toString()
    }

    /** Runs [id] on [before], checks [after], and that one undo puts [before] back. */
    private fun check(id: String, before: String, after: String) {
        val editor = editor(before)
        val command = StringManipulation.command(id)!!
        assertTrue(command.applies(editor), "$id applies to $before")
        assertTrue(command.run(editor), "$id changes $before")
        assertEquals(after, marked(editor), id)
        editor.undo.undo()
        assertEquals(before.filter { it !in "‸«»" }, editor.text, "$id is one undo step")
    }

    @Test
    fun caseChangesEachSelectionAndTheWordAtACaret() {
        check("to-camel-case", "«hello world» and «Foo_bar-baz»", "«helloWorld» and «fooBarBaz»")
        check("to-pascal-case", "«user_name» x ‸http_server", "«UserName» x ‸HttpServer")
        check("to-snake-case", "«HTTPServerError» «parseJSON2»", "«http_server_error» «parse_json2»")
        check("to-screaming-snake-case", "val «maxSize»", "val «MAX_SIZE»")
        check("to-kebab-case", "«backgroundColor»", "«background-color»")
        check("to-dot-case", "«appWindowTitle»", "«app.window.title»")
        check("to-title-case", "«the quick_brown fox»", "«The Quick Brown Fox»")
        check("to-sentence-case", "«THE QUICK brown»", "«The quick brown»")
        check("to-upper-case", "«abc» d «ef»", "«ABC» d «EF»")
        check("to-lower-case", "«ABC» D «EF»", "«abc» D «ef»")
        check("invert-case", "«aBc»", "«AbC»")
        // A selection of code changes each name in it, its punctuation left.
        check("to-snake-case", "«val maxSize = minSize + 1»", "«val max_size = min_size + 1»")
        // A caret keeps its place in the word.
        check("to-snake-case", "ma‸xSize", "ma‸x_size")
    }

    @Test
    fun lineCommandsTakeEachSelectionsLinesOrTheWholeText() {
        check("sort-lines", "«c\nb\na»\n\nz\ny", "«a\nb\nc»\n\nz\ny")
        check("sort-lines-descending", "‸b\nc\na", "‸c\nb\na")
        check("sort-lines-by-length", "«ccc\na\nbb»", "«a\nbb\nccc»")
        check("sort-lines-ignoring-case", "«b\nA\na\nB»", "«A\na\nB\nb»")
        check("reverse-lines", "«1\n2\n3»\nx\n«4\n5»", "«3\n2\n1»\nx\n«5\n4»")
        check("remove-duplicate-lines", "«a\nb\na\nc\nb»\nend", "«a\nb\nc»\nend")
        check("trim-lines", "«  a  \n\tb»", "«a\nb»")
        // A selection ending at a line's start leaves that line out.
        check("reverse-lines", "«1\n2\n»3", "«2\n1»\n3")
        check("join-lines", "one‸\n    two\nthree", "one‸ two\nthree")
        check("join-lines", "«a\n  b\n  c»\nd", "«a b c»\nd")
        check("align-to-columns", "«val a = 1\nval bbb = 2\nval cc = 3»", "«val a   = 1\nval bbb = 2\nval cc  = 3»")
        check("align-to-columns", "«a, bb, c\naaa, b, cc»", "«a,   bb, c\naaa, b,  cc»")
        val editor = editor("«1\n2\n3\n4\n5»")
        StringManipulation.random = Random(7)
        assertTrue(StringManipulation.command("shuffle-lines")!!.run(editor))
        assertEquals(listOf("1", "2", "3", "4", "5"), editor.text.lines().sorted(), "shuffle keeps every line")
        StringManipulation.random = Random.Default
    }

    @Test
    fun escapesAndTheirUndoingRoundTrip() {
        check("escape-java", "«say \"hi\"\\n»", "«say \\\"hi\\\"\\\\n»")
        check("unescape-java", "«a\\tb\\u0041\\\"»", "«a\tbA\"»")
        check("escape-kotlin", "«cost \$5»", "«cost \\\$5»")
        check("escape-json", "«a\"b\n»", "«a\\\"b\\n»")
        check("unescape-json", "«\\/x\\n»", "«/x\n»")
        check("escape-xml", "«<a href='x'>&</a>»", "«&lt;a href=&apos;x&apos;&gt;&amp;&lt;/a&gt;»")
        check("unescape-xml", "«&lt;b&gt; &#65;&#x42;»", "«<b> AB»")
        check("escape-html", "«\"5 > 3\"»", "«&quot;5 &gt; 3&quot;»")
        check("unescape-html", "«&copy; 2026 &mdash; &nbsp;&amp;»", "«© 2026 —  &»")
        check("escape-regex", "«a.b*(c)»", "«a\\.b\\*\\(c\\)»")
        check("unescape-regex", "«a\\.b\\*»", "«a.b*»")
        // Nothing selected, nothing to escape.
        assertFalse(StringManipulation.command("escape-java")!!.applies(editor("a‸b")))
    }

    @Test
    fun encodingsRoundTripAndLeaveWhatDoesNotDecode() {
        check("encode-base64", "«héllo» «x»", "«aMOpbGxv» «eA==»")
        check("decode-base64", "«aMOpbGxv»", "«héllo»")
        check("encode-url", "«a b&c=d/é»", "«a%20b%26c%3Dd%2F%C3%A9»")
        check("decode-url", "«a%20b+c»", "«a b+c»")
        check("encode-hex", "«Hi»", "«4869»")
        check("decode-hex", "«48 69»", "«Hi»")
        val bad = editor("«not base64!» «aGk=»")
        assertTrue(StringManipulation.command("decode-base64")!!.run(bad))
        assertEquals("«not base64!» «hi»", marked(bad), "what is not Base64 is left as it is")
    }

    @Test
    fun numbersStepAtEachCaretAndInEachSelection() {
        check("increment-numbers", "x = 4‸1, y = ‸9", "x = 4‸2, y = ‸10")
        check("decrement-numbers", "«a1 -1 c007 d10»", "«a0 -2 c006 d9»")
        check("decrement-numbers", "v = ‸0", "v = ‸-1")
        check("increment-numbers", "«99999999999999999999»", "«100000000000000000000»")
        assertFalse(StringManipulation.command("increment-numbers")!!.applies(editor("no ‸number")))
    }

    /** The number at each caret, against the pattern that says what a number is. */
    @Test
    fun theNumberAtTheCaretIsThePatterns() {
        val pattern = Regex("""(?<![\p{L}\p{N}_])-?\d+|\d+""")
        val pieces = listOf("-", "-", "1", "07", "9", " ", "a", "_", "é", "²", ".")
        val random = Random(32)
        repeat(3000) {
            val line = List(random.nextInt(1, 8)) { pieces.random(random) }.joinToString("")
            val all = pattern.findAll(line).toList()
            for (column in 0..line.length) {
                val editor = CodeEditor(line, Language.PLAIN).also { it.select(listOf(Selection(Place(0, column)))) }
                val number = all.firstOrNull { column >= it.range.first && column <= it.range.last + 1 }
                val command = StringManipulation.command("increment-numbers")!!
                assertEquals(number != null, command.applies(editor), "$line at $column")
                if (number == null) continue
                command.run(editor)
                val text = editor.buffer.line(0)
                assertEquals(line.substring(0, number.range.first), text.take(number.range.first), "$line at $column")
                assertEquals((number.value.toInt() + 1), text.substring(number.range.first, text.length - (line.length - number.range.last - 1)).toInt(), "$line at $column")
            }
        }
    }

    /** Every key asks whether the number commands apply: in a line of 200,000 characters that took minutes natively. */
    @Test
    fun aVeryLongLineIsNotSearchedForTheNumberAtTheCaret() {
        val editor = CodeEditor("word ".repeat(40_000) + "41", Language.PLAIN)
        val command = StringManipulation.command("increment-numbers")!!
        val took = measureTime {
            editor.select(listOf(Selection(Place(0, 100_000))))
            repeat(100) { assertFalse(command.applies(editor)) }
            editor.select(listOf(Selection(Place(0, 200_002))))
            assertTrue(command.run(editor))
            editor.select(listOf(Selection(Place(0, 0), Place(0, 200_002))))
            assertTrue(command.run(editor))
        }
        assertTrue(editor.buffer.line(0).endsWith(" 43"))
        assertTrue(took < 5.seconds, "took $took")
    }

    @Test
    fun quotesSwapInTheSelectionAndTheStringAtACaret() {
        check("swap-quotes", "«'a' \"b\"»", "«\"a\" 'b'»")
        check("swap-quotes", "x = \"he‸llo\" + 'y'", "x = 'he‸llo' + 'y'")
        assertEquals(StringFamily.entries.toSet(), StringManipulation.commands.map { it.family }.toSet(), "every family has commands")
        assertEquals(StringManipulation.commands.size, StringManipulation.commands.map { it.id }.toSet().size, "ids are each one's own")
    }
}
