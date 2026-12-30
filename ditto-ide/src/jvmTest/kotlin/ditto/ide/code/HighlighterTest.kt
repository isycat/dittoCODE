package ditto.ide.code

import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.languages.YamlLanguage
import ditto.ide.slang.SlangLanguage
import ditto.ide.textmate.Grammars
import ditto.ide.textmate.TextMateLexer
import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Highlighting worked out line by line as asked, and read again after a change only as far as it has to be. */
class HighlighterTest {
    private val spanA = HighlightKey.of("SPAN_A")
    private val spanB = HighlightKey.of("SPAN_B")

    private fun keys(highlighter: Highlighter, buffer: TextBuffer, line: Int): List<Pair<String, String>> {
        val tokens = highlighter.tokens(line)
        return (tokens.indices step 3).map { buffer.line(line).substring(tokens[it], tokens[it + 1]) to HighlightKey.byId(tokens[it + 2]).name }
    }

    @Test
    fun slangIsColouredAsItWasBefore() {
        val buffer = TextBuffer("#include \"x.slang\"\n[shader(\"vertex\")]\nfloat4 main(uint id : SV_VertexID) { return 1.5f; } // done\n/* open\nstill */ int x;")
        val highlighter = Highlighter(buffer, SlangLanguage.lexer())
        assertEquals(listOf("#include \"x.slang\"" to "SLANG_PREPROCESSOR"), keys(highlighter, buffer, 0))
        assertEquals(listOf("shader" to "SLANG_ATTRIBUTE", "\"vertex\"" to "SLANG_STRING"), keys(highlighter, buffer, 1))
        assertEquals(
            listOf("float4" to "SLANG_BUILTIN_TYPE", "uint" to "SLANG_BUILTIN_TYPE", "return" to "SLANG_KEYWORD", "1.5f" to "SLANG_NUMBER", "// done" to "SLANG_LINE_COMMENT"),
            keys(highlighter, buffer, 2),
        )
        assertEquals(listOf("/* open" to "SLANG_BLOCK_COMMENT"), keys(highlighter, buffer, 3))
        assertEquals(listOf("still */" to "SLANG_BLOCK_COMMENT", "int" to "SLANG_BUILTIN_TYPE"), keys(highlighter, buffer, 4))
    }

    @Test
    fun aChangeReadsOnlyTheLinesItTouchesUnlessItOpensOrClosesSomething() {
        val buffer = TextBuffer((1..2000).joinToString("\n") { "float a$it = $it.0;" })
        val highlighter = Highlighter(buffer, SlangLanguage.lexer())
        highlighter.readUpTo(1999)
        val read = highlighter.linesRead
        buffer.replace(Place(500, 0), Place(500, 0), "int ")
        highlighter.readUpTo(1999)
        assertEquals(read + 1, highlighter.linesRead, "a word typed re-reads its own line alone")

        // Opening a block comment re-reads to the end, closing it again too, and lines then stand as they were.
        buffer.replace(Place(100, 0), Place(100, 0), "/*")
        highlighter.readUpTo(1999)
        assertEquals(listOf("float a102 = 102.0;" to "SLANG_BLOCK_COMMENT"), keys(highlighter, buffer, 101))
        buffer.replace(Place(100, 0), Place(100, 2), "")
        highlighter.readUpTo(1999)
        assertTrue(keys(highlighter, buffer, 101).first() == "float" to "SLANG_BUILTIN_TYPE")

        // Lines put in and taken out keep what follows them in step.
        buffer.replace(Place(10, 0), Place(10, 0), "/* a\nb\nc */\n")
        assertEquals(listOf("c */" to "SLANG_BLOCK_COMMENT"), keys(highlighter, buffer, 12))
        assertEquals("a11", buffer.line(13).substring(6, 9))
        assertEquals(listOf("float" to "SLANG_BUILTIN_TYPE", "11.0" to "SLANG_NUMBER"), keys(highlighter, buffer, 13))
        buffer.replace(Place(10, 0), Place(13, 0), "")
        assertEquals(listOf("float" to "SLANG_BUILTIN_TYPE", "11.0" to "SLANG_NUMBER"), keys(highlighter, buffer, 10))
    }

    /** Marks over text no lexer colours, read back as each mark's text and key. */
    private fun marked(lines: List<IntArray?>, text: String, edit: (TextBuffer) -> Unit): List<List<Pair<String, String>>> {
        val buffer = TextBuffer(text)
        val highlighter = Highlighter(buffer, object : Lexer {
            override val start: Any = Unit
            override fun line(line: String, state: Any, out: LineTokens): Any = state
        })
        highlighter.mark(lines)
        edit(buffer)
        // No lexer coloured the text, so plain text lies under each mark, as IntelliJ's lexer gives every character a token.
        return (0 until buffer.lineCount).map { line -> keys(highlighter, buffer, line).map { (text, key) -> text to key.removePrefix("TEXT/") } }
    }

    @Test
    fun marksMoveWithEditsAsIntelliJsRangeMarkersDo() {
        val a = HighlightKey.of("MARK_A")
        val b = HighlightKey.of("MARK_B")
        // `count + total`: count marked A, total marked B.
        val lines = listOf(intArrayOf(0, 5, a.id, 8, 13, b.id))
        val text = "count + total"
        // Typing inside a mark grows it; typing at its start or end leaves the new text outside it.
        assertEquals(listOf(listOf("couXnt" to "MARK_A", "total" to "MARK_B")), marked(lines, text) { it.replace(Place(0, 3), Place(0, 3), "X") })
        assertEquals(listOf(listOf("count" to "MARK_A", "total" to "MARK_B")), marked(lines, text) { it.replace(Place(0, 0), Place(0, 0), "X") })
        assertEquals(listOf(listOf("count" to "MARK_A", "total" to "MARK_B")), marked(lines, text) { it.replace(Place(0, 5), Place(0, 5), "X") })
        // Deleting inside a mark shrinks it; deleting across one mark's end and another's start trims both.
        assertEquals(listOf(listOf("cnt" to "MARK_A", "total" to "MARK_B")), marked(lines, text) { it.replace(Place(0, 1), Place(0, 3), "") })
        assertEquals(listOf(listOf("cou" to "MARK_A", "tal" to "MARK_B")), marked(lines, text) { it.replace(Place(0, 3), Place(0, 10), "") })
        // Enter between the marks: each stays with its text, the second on the new line.
        assertEquals(listOf(listOf("count" to "MARK_A"), listOf("total" to "MARK_B")), marked(lines, text) { it.replace(Place(0, 6), Place(0, 6), "\n  ") })
        // Enter inside a mark splits its text, which is no longer the name it marked: it is dropped.
        assertEquals(listOf(listOf(), listOf("total" to "MARK_B")), marked(lines, text) { it.replace(Place(0, 2), Place(0, 2), "\n") })
        // Joining two lines keeps both lines' marks, the second's moved along.
        val two = listOf(intArrayOf(0, 5, a.id), intArrayOf(2, 7, b.id))
        assertEquals(listOf(listOf("count" to "MARK_A", "total" to "MARK_B")), marked(two, "count\n  total") { it.replace(Place(0, 5), Place(1, 2), " + ") })
    }

    /** Reads on as the view does, a slice a frame, until every line asked for is read. */
    private fun readAll(highlighter: Highlighter) {
        val until = System.nanoTime() + 60_000_000_000L
        while (!highlighter.readOn(System.nanoTime() + 4_000_000L)) {
            assertTrue(System.nanoTime() < until, "read within a minute")
            Thread.sleep(2)
        }
    }

    @Test
    fun aVeryLongLineIsReadOnAThreadOfItsOwnTheLinesBeforeItShowingAsTheyRead() {
        val long = "{\"speed\":4.5,\"name\":\"a value\"} ".repeat(20_000)
        val text = "[\n$long\n\"end\"]"
        val buffer = TextBuffer(text)
        val highlighter = Highlighter(buffer, JsonLanguage.lexer())
        holdingLongLines(LongLines.reader) {
            highlighter.tokens(2)
            assertEquals(1L, highlighter.linesRead, "the line before the long one is read where it was asked for, the long one not")
            assertTrue(highlighter.readingLongLine && !highlighter.caughtUp, "the long line is being read on a thread of its own")
            assertEquals(0, highlighter.tokens(1).size, "until it is read, it shows what it had: nothing yet")
            assertEquals(0, highlighter.tokens(2).size, "the line after it, which begins where it ends, waits for it")
            assertTrue(highlighter.tokens(2, guess = true).isNotEmpty(), "drawn, it shows colours guessed from its indent until it is read")
            assertTrue(highlighter.tokens(0).isNotEmpty())
        }
        readAll(highlighter)
        // As the lines read one after another where they are asked for, the long one too.
        val alone = Highlighter(TextBuffer(text), JsonLanguage.lexer())
        alone.readUpTo(2)
        assertEquals(3L, alone.linesRead)
        for (line in 0..2) assertContentEquals(alone.tokens(line), highlighter.tokens(line), "line $line")
        assertTrue(highlighter.tokens(1).size > 100_000)
    }

    @Test
    fun manyShortLinesAreReadOnTheLongLinesThreadAndEditsWhileTheyAreReadStand() {
        val text = (0 until 40_000).joinToString("\n") { if (it % 7 == 0) "\"a \\\"$it\\\"\"," else "{\"k$it\": [$it, true, null]}," }
        val buffer = TextBuffer(text)
        val highlighter = Highlighter(buffer, JsonLanguage.lexer())
        holdingLongLines(LongLines.reader) {
            highlighter.tokens(30_000)
            assertEquals(0L, highlighter.linesRead, "the view's thread read none of them")
            assertTrue(!highlighter.caughtUp)
            // While they are read: a change after them, one before, one among them, and a string opened that runs on.
            buffer.replace(Place(35_000, 0), Place(35_000, 0), "1, ")
            buffer.replace(Place(10, 2), Place(10, 2), "\n")
            highlighter.tokens(30_000)
            buffer.replace(Place(20_000, 0), Place(20_001, 0), "\"open")
            highlighter.tokens(39_999)
        }
        readAll(highlighter)
        val alone = Highlighter(TextBuffer(buffer.text), JsonLanguage.lexer())
        alone.readUpTo(buffer.lineCount - 1)
        for (line in 0 until buffer.lineCount) assertContentEquals(alone.tokens(line), highlighter.tokens(line), "line $line")
    }

    @Test
    fun aLongLineOfATextMateGrammarChangedIsReadApartItsColoursMovedAlongMeanwhile() {
        val grammars = Grammars.installed
        val registry = grammars.registry(VsCodeThemes.bundled("Dark 2026")!!.textMateTheme())
        val lexer = TextMateLexer(grammars.grammar(registry, "markdown")!!)
        // Few spans, so a slow machine reads it well within the time a grammar gives one line, past which the rest stays plain.
        val long = ("See **bold** and `code` at [a link](https://example.com/a). " + "words with nothing to colour ".repeat(18)).repeat(20)
        val buffer = TextBuffer("# Title\n$long\n- after")
        val highlighter = Highlighter(buffer, lexer)
        val before = highlighter.tokens(1)
        assertTrue(long.length > LaidLine.LONG_LINE && before.size > 300 && highlighter.linesRead == 2L, "read where it is asked for the first time, so it opens in its colours")
        val at = long.length / 2 + 1
        holdingLongLines(LongLines.reader) {
            for (typed in 0 until 3) {
                buffer.replace(Place(1, at + typed), Place(1, at + typed), "x")
                val shown = highlighter.tokens(1)
                assertEquals(2L, highlighter.linesRead, "the view's thread does not read it")
                assertEquals(before.size, shown.size)
                val moved = IntArray(before.size) { if (it % 3 != 2 && before[it] >= at) before[it] + typed + 1 else before[it] }
                assertContentEquals(moved, shown, "what stood after the letter moves with it")
            }
            buffer.replace(Place(1, at), Place(1, at + 3), "")
            assertContentEquals(before, highlighter.tokens(1), "taken out again, they stand as they stood")
            buffer.replace(Place(1, 0), Place(1, 0), "**")
        }
        readAll(highlighter)
        val alone = Highlighter(TextBuffer(buffer.text), lexer)
        alone.readUpTo(2)
        for (line in 0..2) assertContentEquals(alone.tokens(line), highlighter.tokens(line), "line $line")
    }

    @Test
    fun oneGrammarReadFromSeveralThreadsReadsEachLineAsItWouldAlone() {
        val grammars = Grammars.installed
        fun lexer() = TextMateLexer(grammars.grammar(grammars.registry(VsCodeThemes.bundled("Dark 2026")!!.textMateTheme()), "markdown")!!)
        val text = "# Title\n- a **bold** `code`\n```kotlin\nval a = \"b\"\n```\n> [link](https://example.com)\n<b>x</b>\n\n".repeat(60)
        fun read(lexer: TextMateLexer): List<List<Int>> = Highlighter(TextBuffer(text), lexer).let { h ->
            h.readUpTo(Int.MAX_VALUE)
            List(text.count { it == '\n' }) { h.tokens(it).toList() }
        }
        val alone = read(lexer())
        val shared = lexer()
        val results = java.util.concurrent.ConcurrentLinkedQueue<List<List<Int>>>()
        val threads = List(4) { kotlin.concurrent.thread { results += read(shared) } }
        threads.forEach { it.join() }
        assertEquals(4, results.size)
        for (result in results) assertEquals(alone, result)
    }

    @Test
    fun aLongLineChangedWhileItIsReadIsReadAgainAsItNowStands() {
        val long = "{\"speed\":4.5,\"name\":\"a value\"} ".repeat(20_000)
        val buffer = TextBuffer("[\n$long\n1]")
        val highlighter = Highlighter(buffer, JsonLanguage.lexer())
        holdingLongLines(LongLines.reader) {
            highlighter.tokens(2)
            // A string opened at the long line's start: what was being read for it before stands no longer.
            buffer.replace(Place(1, 0), Place(1, 0), "\"")
            highlighter.tokens(2)
        }
        readAll(highlighter)
        val alone = Highlighter(TextBuffer(buffer.text), JsonLanguage.lexer())
        alone.readUpTo(2)
        for (line in 0..2) assertContentEquals(alone.tokens(line), highlighter.tokens(line), "line $line")
        assertTrue(HighlightKey.byId(highlighter.tokens(1)[2]).name.contains("STRING"), "the long line reads as a string now")
    }

    @Test
    fun aLexerThatKeepsSomethingBetweenLinesReadsALongLineWhereItIsAskedFor() {
        val buffer = TextBuffer("x".repeat(LaidLine.LONG_LINE * 2))
        val highlighter = Highlighter(buffer, object : Lexer {
            override val start: Any = Unit
            override fun line(line: String, state: Any, out: LineTokens): Any = state.also { out.add(0, 1, spanA) }
        })
        holdingLongLines(LongLines.reader) {
            assertEquals(3, highlighter.tokens(0).size, "read here, the reading thread held")
        }
    }

    @Test
    fun marksMergeOverALongLinesManySpansAsEachAloneWouldAndInTimeWithTheirNumber() {
        // A span every two characters, as a minified file's punctuation and names give, and marks over them, some over others.
        val length = 300_000
        val lexer = object : Lexer {
            override val start: Any = Unit
            override fun line(line: String, state: Any, out: LineTokens): Any {
                for (at in 0 until line.length - 1 step 2) out.add(at, at + 1, if (at % 4 == 0) spanA else spanB)
                return state
            }
        }
        val random = java.util.Random(7)
        val marks = IntArray(3 * 3_000).also { m ->
            for (i in 0 until 3_000) {
                val start = random.nextInt(length - 50)
                m[i * 3] = start
                m[i * 3 + 1] = start + 1 + random.nextInt(40)
                m[i * 3 + 2] = (if (i % 2 == 0) spanB else spanA).id
            }
        }
        val highlighter = Highlighter(TextBuffer("y".repeat(length)), lexer)
        highlighter.mark(listOf(marks))
        // Merged spans by spans, each edge looked up among them all, it took minutes.
        var merged = IntArray(0)
        val started = System.nanoTime()
        val merging = Thread { merged = highlighter.tokens(0, Long.MAX_VALUE) }.apply { isDaemon = true; start(); join(10_000) }
        assertTrue(!merging.isAlive, "merged in time with the spans' number, not their square")
        println("300,000 characters, 150,000 spans and 3,000 marks merge in ${(System.nanoTime() - started) / 1e6} ms")
        // Each character's key is the lexer's with every mark over it stacked, in the order given.
        val keyAt = IntArray(length) { -1 }
        for (i in merged.indices step 3) for (c in merged[i] until merged[i + 1]) keyAt[c] = merged[i + 2]
        // Bucket marks by start/64 (every mark is <= 41 chars wide) so verifying 20,000 columns checks only overlapping marks.
        val buckets = Array((length shr 6) + 2) { ArrayList<Int>(2) }
        for (i in 0 until 3_000) {
            val s = marks[i * 3]
            val e = marks[i * 3 + 1]
            for (b in (s shr 6)..((e - 1) shr 6)) buckets[b].add(i)
        }
        val seen = java.util.BitSet(length)
        var checked = 0
        val over = ArrayList<HighlightKey>(4)
        while (checked < 20_000) {
            val c = random.nextInt(length)
            if (seen.get(c)) continue
            seen.set(c)
            checked++
            val lexed = if (c % 2 == 0) (if (c % 4 == 0) spanA else spanB) else null
            over.clear()
            for (i in buckets[c shr 6]) if (marks[i * 3] <= c && c < marks[i * 3 + 1]) over.add(HighlightKey.byId(marks[i * 3 + 2]))
            val expected = when {
                lexed == null && over.isEmpty() -> -1
                over.isEmpty() -> lexed!!.id
                else -> HighlightKey.stacked(*(listOf(lexed ?: DefaultKeys.TEXT) + over).toTypedArray()).id
            }
            assertEquals(expected, keyAt[c], "character $c")
        }
    }

    @Test
    fun aHugeTextKeepsSpansOnlyNearWhereLinesWereAskedForAndReadsTheRestAgainAsTheyWere() {
        // A lexer with a state across lines: inside a comment from "/*" to "*/".
        val lexer = object : Lexer {
            override val start: Any = false

            override fun line(line: String, state: Any, out: LineTokens): Any {
                var inside = state as Boolean
                if (line.contains("/*")) inside = true
                out.add(0, line.length, if (inside) spanA else spanB)
                if (line.contains("*/")) inside = false
                return inside
            }
        }
        val random = kotlin.random.Random(11)
        val lines = List(300_000) { i -> when (random.nextInt(200)) { 0 -> "/* $i"; 1 -> "$i */"; else -> "line $i" } }
        val buffer = TextBuffer(lines.joinToString("\n"))
        val highlighter = Highlighter(buffer, lexer)
        // Each line's spans and the state it begins in, read from the first line on.
        fun truth(): Pair<List<IntArray>, List<Any>> {
            var state: Any = lexer.start
            val begins = ArrayList<Any>()
            val spans = List(buffer.lineCount) { i -> begins += state; LineTokens().let { out -> state = lexer.line(buffer.line(i), state, out); out.toArray() } }
            return spans to begins
        }
        highlighter.readUpTo(buffer.lineCount - 1)
        var (expected, begins) = truth()
        for (line in listOf(0, 1, 150_000, buffer.lineCount - 1)) assertContentEquals(expected[line], highlighter.tokens(line, Long.MAX_VALUE / 4), "line $line")
        repeat(40) { step ->
            val at = random.nextInt(buffer.lineCount)
            when (random.nextInt(3)) {
                0 -> buffer.replace(Place(at, 0), Place(at, 0), listOf("/* opened\n", "closed */\n", "plain\n", "a\nb\nc\n").random(random))
                1 -> buffer.replace(Place(at, 0), Place(minOf(buffer.lineCount - 1, at + random.nextInt(1, 300)), 0), "")
                else -> buffer.replace(Place(at, 0), Place(at, 0), "x")
            }
            truth().let { expected = it.first; begins = it.second }
            // Lines asked for here and there, near the change and far from it, as views and reading would.
            highlighter.readUpTo(buffer.lineCount - 1)
            for (k in 0 until 30) {
                val line = if (k % 3 == 0) minOf(buffer.lineCount - 1, at + k) else random.nextInt(buffer.lineCount)
                assertContentEquals(expected[line], highlighter.tokens(line, Long.MAX_VALUE / 4), "step $step, line $line")
                assertEquals(begins[line], highlighter.stateAt(line), "step $step, state at $line")
            }
        }
    }

    @Test
    fun linesFarAheadOfReadingShowColoursGuessedFromTheirIndentThenTheirOwn() {
        val text = buildString {
            append("{\n  \"items\": [\n")
            repeat(60_000) { append("    {\n      \"id\": $it,\n      \"name\": \"n$it\",\n      \"on\": true\n    },\n") }
            append("    {}\n  ]\n}")
        }
        val buffer = TextBuffer(text)
        val highlighter = Highlighter(buffer, JsonLanguage.lexer())
        val exact = Highlighter(TextBuffer(text), JsonLanguage.lexer())
        val far = buffer.lineCount - 4
        // Asked with no time to read: guessed, and for JSON laid out so, as its own reading gives them.
        for (line in far - 6..far) {
            val guessed = highlighter.tokens(line, budgetNanos = 0, guess = true)
            assertTrue(guessed.isNotEmpty(), "line $line coloured")
            exact.readUpTo(line)
            assertContentEquals(exact.tokens(line), guessed, "line $line")
        }
        // Only a view drawing a line asks for a guess; a reader of many lines gets nothing until they are read.
        assertEquals(0, Highlighter(TextBuffer(text), JsonLanguage.lexer()).tokens(far, budgetNanos = 0).size)
        // An edit lets the guesses go.
        buffer.replace(Place(far, 6), Place(far, 6), "x")
        assertTrue(highlighter.tokens(far, budgetNanos = 0, guess = true).isNotEmpty())
    }

    @Test
    fun lexerStatesAreReusedAcrossPlainLines() {
        val out = LineTokens()

        // YAML: plain lines and flow lines reuse cached State instances instead of allocating per line.
        val yaml = YamlLanguage.lexer()
        var yState = yaml.start
        for (line in listOf("a: 1", "  - item", "  - b: 2", "c: [1, 2]", "d: |", "  block line", "e: 3")) {
            out.clear()
            yState = yaml.line(line, yState, out)
        }
        assertSame(yaml.start, yState, "YAML returns to start singleton after block scalar")
        out.clear()
        val yFlow1 = yaml.line("a: [", yaml.start, out)
        out.clear()
        val yFlow2 = yaml.line("  1,", yFlow1, out)
        assertSame(yFlow1, yFlow2, "YAML reuses cached flow state across lines")
        out.clear()
        val yClosed = yaml.line("]", yFlow2, out)
        assertSame(yaml.start, yClosed, "YAML returns to start singleton when flow closes")

        // TOML: top-level headers, pairs, and blank lines reuse TOP_KEY / TOP_VAL singletons.
        val toml = TomlLanguage.lexer()
        out.clear()
        val tHeader = toml.line("[section]", toml.start, out)
        out.clear()
        val tPair = toml.line("key = \"value\"", tHeader, out)
        assertSame(tHeader, tPair, "TOML reuses top-level post-value state singleton")
        out.clear()
        val tBlank = toml.line("", tPair, out)
        assertSame(toml.start, tBlank, "TOML reuses start singleton on blank top-level line")

        // Kotlin: plain lines, KDoc lines, and raw string lines reuse State singletons.
        val kotlin = KotlinLanguage.lexer()
        out.clear()
        val kPlain = kotlin.line("val x = \"hello \$name\" + 1", kotlin.start, out)
        assertSame(kotlin.start, kPlain, "Kotlin reuses start singleton on plain line")
        out.clear()
        val kTemplate = kotlin.line("val y = \"a \${1 + 2} b\"", kotlin.start, out)
        assertSame(kotlin.start, kTemplate, "Kotlin reuses start singleton after single-line template")
        out.clear()
        val kDoc1 = kotlin.line("/**", kotlin.start, out)
        out.clear()
        val kDoc2 = kotlin.line(" * @param x value", kDoc1, out)
        assertSame(kDoc1, kDoc2, "Kotlin reuses KDoc state singleton")
        out.clear()
        val kDocEnd = kotlin.line(" */", kDoc2, out)
        assertSame(kotlin.start, kDocEnd, "Kotlin returns to start singleton after KDoc closes")
        out.clear()
        val kRaw1 = kotlin.line("val s = \"\"\"", kotlin.start, out)
        out.clear()
        val kRaw2 = kotlin.line("  body", kRaw1, out)
        assertSame(kRaw1, kRaw2, "Kotlin reuses raw string state singleton")
        out.clear()
        val kRawEnd = kotlin.line("\"\"\"", kRaw2, out)
        assertSame(kotlin.start, kRawEnd, "Kotlin returns to start singleton after raw string closes")

        // JSON: unchanged nested lines reuse prev; returning to top level reuses start singleton.
        val json = JsonLanguage.lexer()
        out.clear()
        val jOpen = json.line("{", json.start, out)
        out.clear()
        val jProp = json.line("  \"a\": true,", jOpen, out)
        assertSame(jOpen, jProp, "JSON reuses state when nesting and expectsKey stay equal")
        out.clear()
        val jClose = json.line("}", jProp, out)
        assertSame(json.start, jClose, "JSON returns to start singleton when root closes")
    }

    @Test
    fun longCatchUpSkipsOffScreenTokenAllocationsWhileKeepingExactCheckpointsAcrossEdits() {
        // 80,000 lines (> KEEP_NEAR) with a stateful block-comment lexer, plus a long line far behind the jump target.
        val lines = Array(80_000) { i ->
            when {
                i == 5_000 -> "/* block comment start"
                i == 5_010 -> "block comment end */"
                i == 12_345 -> "float x = 1.0; " + "a ".repeat(LaidLine.LONG_LINE)
                else -> "float v$i = $i.0;"
            }
        }
        val buffer = TextBuffer(lines.joinToString("\n"))
        val highlighter = Highlighter(buffer, SlangLanguage.lexer())
        val exact = Highlighter(TextBuffer(buffer.text), SlangLanguage.lexer())

        // Jump straight to the end: off-screen lines keep only checkpoints, while the window near the end and long lines keep spans.
        assertTrue(highlighter.readUpTo(buffer.lineCount - 1))
        assertTrue(exact.readUpTo(buffer.lineCount - 1))
        val readsAfterJump = highlighter.linesRead
        assertEquals(buffer.lineCount.toLong(), readsAfterJump)
        assertContentEquals(exact.tokens(buffer.lineCount - 1), highlighter.tokens(buffer.lineCount - 1))
        assertEquals(readsAfterJump, highlighter.linesRead, "target window kept its spans without re-reading")

        // The long line far behind kept its spans so asking for it does not re-read on the UI thread.
        assertContentEquals(exact.tokens(12_345), highlighter.tokens(12_345))
        assertEquals(readsAfterJump, highlighter.linesRead, "long line kept its spans during catch-up")

        // A normal off-screen line reads back cleanly from its nearest checkpoint (<= 64 lines back) with exact comment state.
        assertEquals(listOf("float v5005 = 5005.0;" to "SLANG_BLOCK_COMMENT"), keys(highlighter, buffer, 5_005))
        assertTrue(highlighter.linesRead - readsAfterJump <= 64, "checkpoint re-read is bounded by KEPT_EVERY")

        // Opening and closing a block comment near the top shifts/invalidates stale checkpoints cleanly (closing at line 5,011's `*/`).
        buffer.replace(Place(100, 0), Place(100, 0), "/*\n")
        assertTrue(highlighter.readUpTo(buffer.lineCount - 1))
        assertEquals(listOf("float v1000 = 1000.0;" to "SLANG_BLOCK_COMMENT"), keys(highlighter, buffer, 1_001))
        assertTrue(keys(highlighter, buffer, 20_001).first() == "float" to "SLANG_BUILTIN_TYPE")

        // Opening an unclosed block comment after line 5,011 comments out the rest of the file past KEEP_NEAR.
        buffer.replace(Place(10_000, 0), Place(10_000, 0), "/*\n")
        assertTrue(highlighter.readUpTo(buffer.lineCount - 1))
        assertEquals(listOf("float v20000 = 20000.0;" to "SLANG_BLOCK_COMMENT"), keys(highlighter, buffer, 20_002))
        assertEquals(listOf("float v79999 = 79999.0;" to "SLANG_BLOCK_COMMENT"), keys(highlighter, buffer, buffer.lineCount - 1))

        buffer.replace(Place(10_000, 0), Place(10_001, 0), "")
        buffer.replace(Place(100, 0), Place(101, 0), "")
        assertTrue(highlighter.readUpTo(buffer.lineCount - 1))
        assertTrue(keys(highlighter, buffer, 1_000).first() == "float" to "SLANG_BUILTIN_TYPE")
        assertEquals(listOf("float v5005 = 5005.0;" to "SLANG_BLOCK_COMMENT"), keys(highlighter, buffer, 5_005))
        assertTrue(keys(highlighter, buffer, 20_000).first() == "float" to "SLANG_BUILTIN_TYPE")
        assertTrue(keys(highlighter, buffer, buffer.lineCount - 1).first() == "float" to "SLANG_BUILTIN_TYPE")

        // Concurrent lexer via background Run: long catch-up skips off-screen token arrays while preserving long lines and exact states.
        val jsonLines = Array(60_000) { i ->
            when (i) {
                0 -> "["
                59_999 -> "0]"
                5_000 -> "{\"k\": \"" + "x".repeat(LaidLine.LONG_LINE + 32) + "\"},"
                else -> "{\"id\": $i, \"ok\": true},"
            }
        }
        val jsonBuffer = TextBuffer(jsonLines.joinToString("\n"))
        val jsonHighlighter = Highlighter(jsonBuffer, JsonLanguage.lexer())
        val jsonExact = Highlighter(TextBuffer(jsonBuffer.text), JsonLanguage.lexer()).also { it.readUpTo(jsonBuffer.lineCount - 1) }
        jsonHighlighter.tokens(jsonBuffer.lineCount - 1)
        readAll(jsonHighlighter)
        assertContentEquals(jsonExact.tokens(jsonBuffer.lineCount - 1), jsonHighlighter.tokens(jsonBuffer.lineCount - 1))
        assertContentEquals(jsonExact.tokens(5_000), jsonHighlighter.tokens(5_000))
        assertContentEquals(jsonExact.tokens(10_000), jsonHighlighter.tokens(10_000))
        // Edit near top invalidates and re-stabilizes cleanly.
        jsonBuffer.replace(Place(10, 0), Place(10, 0), "\"unclosed")
        jsonHighlighter.tokens(jsonBuffer.lineCount - 1)
        readAll(jsonHighlighter)
        val afterEdit = Highlighter(TextBuffer(jsonBuffer.text), JsonLanguage.lexer()).also { it.readUpTo(jsonBuffer.lineCount - 1) }
        assertContentEquals(afterEdit.tokens(10), jsonHighlighter.tokens(10))
        assertContentEquals(afterEdit.tokens(10_000), jsonHighlighter.tokens(10_000))
        assertContentEquals(afterEdit.tokens(jsonBuffer.lineCount - 1), jsonHighlighter.tokens(jsonBuffer.lineCount - 1))
    }

    @Test
    fun textMateLongJumpRunsOffTheUiThreadWhileFirstScreenStaysSynchronous() {
        val grammars = Grammars.installed
        val registry = grammars.registry(VsCodeThemes.bundled("Dark 2026")!!.textMateTheme())
        val lexer = TextMateLexer(grammars.grammar(registry, "yaml")!!)
        val text = (0 until 2_000).joinToString("\n") { "item_$it: \"value_$it\"" }

        // First screenful (< RUN_APART_LINES) colours synchronously on the first frame.
        val firstScreen = Highlighter(TextBuffer(text), lexer)
        holdingLongLines(LongLines.reader) {
            assertTrue(firstScreen.tokens(40, budgetNanos = Long.MAX_VALUE / 4).isNotEmpty())
            assertTrue(firstScreen.caughtUp, "first viewport colours synchronously")
        }

        // A long jump (>= RUN_APART_LINES, e.g. Ctrl+End) runs on LongLines.reader instead of blocking UI frames.
        val jumped = Highlighter(TextBuffer(text), lexer)
        holdingLongLines(LongLines.reader) {
            jumped.tokens(1_999)
            assertEquals(0L, jumped.linesRead, "long TextMate jump does not lex on the UI thread")
            assertTrue(!jumped.caughtUp)
        }
        readAll(jumped)
        val exact = Highlighter(TextBuffer(text), lexer).also { it.readUpTo(1_999) }
        for (line in listOf(0, 500, 1_500, 1_999)) {
            assertContentEquals(exact.tokens(line), jumped.tokens(line), "line $line")
        }
    }

    @Test
    fun editNearEndKeepsCachedGuessesAboveTheEditAndRelexesOnlyFromEditedLine() {
        val lexed = ArrayList<String>()
        val countingLexer = object : Lexer {
            override val start: Any = 0
            override fun line(line: String, state: Any, out: LineTokens): Any {
                lexed += line
                if (line.isNotEmpty()) out.add(0, line.length, spanA.id)
                return state
            }
        }
        val lines = (0 until 5_000).map { i -> if (i % 50 == 0) "root_$i:" else "  child_$i: $i" }
        val buffer = TextBuffer(lines.joinToString("\n"))
        val highlighter = Highlighter(buffer, countingLexer)

        // Guess the visible viewport near the end without reading from line 0.
        for (line in 4_960..4_999) {
            assertTrue(highlighter.tokens(line, budgetNanos = 0, guess = true).isNotEmpty())
        }
        assertEquals(0, highlighter.cleanLine)
        lexed.clear()

        // Editing line 4,995 preserves cached guesses on 4,960..4,994 and only re-lexes 4,995..4,999.
        buffer.replace(Place(4_995, 2), Place(4_995, 2), "edited_")
        for (line in 4_960..4_999) {
            assertTrue(highlighter.tokens(line, budgetNanos = 0, guess = true).isNotEmpty())
        }
        assertEquals(
            listOf("  edited_child_4995: 4995", "  child_4996: 4996", "  child_4997: 4997", "  child_4998: 4998", "  child_4999: 4999"),
            lexed,
            "lines strictly above the edit must hit cached guesses without walking backward or re-lexing",
        )
    }

    @Test
    fun backgroundRunOverSnapshotHandlesEditsBeforeInsideAndAfterCatchUp() {
        val text = (0 until 40_000).joinToString("\n") { i -> if (i % 100 == 0) "block_$i: |" else "  key_$i: \"val_$i\"" }
        val buffer = TextBuffer(text)
        val highlighter = Highlighter(buffer, YamlLanguage.lexer())
        // Start a background run across > RUN_MOST lines.
        holdingLongLines(LongLines.reader) {
            highlighter.tokens(buffer.lineCount - 1)
            assertTrue(!highlighter.caughtUp)
            // Edit inside the queued first batch invalidates the run cleanly.
            buffer.replace(Place(10, 0), Place(10, 0), "# comment\n")
        }
        readAll(highlighter)
        val exact = Highlighter(TextBuffer(buffer.text), YamlLanguage.lexer()).also { it.readUpTo(buffer.lineCount - 1) }
        for (line in listOf(0, 10, 11, 16_384, 32_768, buffer.lineCount - 1)) {
            assertContentEquals(exact.tokens(line), highlighter.tokens(line), "line $line after catch-up")
        }
        highlighter.close()
        exact.close()
    }
}
