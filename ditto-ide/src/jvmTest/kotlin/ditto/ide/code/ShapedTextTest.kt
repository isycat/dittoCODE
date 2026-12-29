package ditto.ide.code

import org.jetbrains.skia.TextLine
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Code is shaped with the runs it is given, laid out as Skia's own line shaping lays it, characters it lacks drawn by the system's fonts. */
class ShapedTextTest {
    private fun faces() = CodeFaces(listOf("Source Code Pro"), 16f, ligatures = false, lineSpacing = 1.2f, lineHeightPixels = null)

    @Test
    fun codeIsLaidOutAsSkiaLaysOutALine() {
        faces().use { faces ->
            for (text in listOf("val speed = 4.5f", "    launch(speed = 4.5 vary 0.4, spread = 10)", "x", "->")) {
                val shaped = faces.shape(text, bold = false, italic = false)
                TextLine.make(text, faces.font(false, false)).use { line ->
                    assertEquals(line.width, shaped.width, 0.01f, "\"$text\" is as wide")
                    for (k in 0..text.length) assertEquals(line.getCoordAtOffset(k), shaped.coordAt(k), 0.01f, "\"$text\" column $k")
                    for (k in 0..text.length) assertEquals(k, shaped.offsetAt(line.getCoordAtOffset(k) + 0.2f), "a click by column $k of \"$text\"")
                }
                shaped.close()
            }
        }
    }

    @Test
    fun charactersTheFaceLacksAreDrawnAndTakeTheirPlace() {
        faces().use { faces ->
            val text = "// 火花 sparks"
            faces.shape(text, bold = false, italic = false).use { shaped ->
                assertTrue(shaped.blob != null)
                for (k in 1..text.length) assertTrue(shaped.coordAt(k) > shaped.coordAt(k - 1), "column $k of \"$text\" is past column ${k - 1}")
                assertEquals(shaped.width, shaped.coordAt(text.length), 0.01f)
            }
        }
    }

    @Test
    fun textReadRightToLeftStaysWithinItsLine() {
        faces().use { faces ->
            val text = "val s = \"שלום\""
            faces.shape(text, bold = false, italic = false).use { shaped ->
                for (k in 0..text.length) assertTrue(shaped.coordAt(k) in 0f..shaped.width, "column $k of \"$text\" lies on it")
                // The Hebrew word reads leftward: its first letter lies right of its last.
                assertTrue(shaped.coordAt(9) > shaped.coordAt(12), "the word runs right to left")
            }
        }
    }

    @Test
    fun aVeryLongLineIsShapedInTimeInStepWithItsLength() {
        faces().use { faces ->
            // A minified file is one line of this length; the IDE froze drawing one (F2 on a file opened it).
            val text = "{\"speed\":4.5,\"vary\":0.4}".repeat(8_000)
            val started = System.nanoTime()
            faces.shape(text, bold = false, italic = false).use { shaped ->
                assertEquals(shaped.width, shaped.coordAt(text.length), 0.5f)
                for (k in 1..text.length step 997) assertTrue(shaped.coordAt(k) > shaped.coordAt(k - 1), "column $k is past the one before")
            }
            val seconds = (System.nanoTime() - started) / 1e9
            assertTrue(seconds < 5, "${text.length} characters shaped in $seconds s")
        }
    }

    @Test
    fun aLongLineOfManySpansLaysOutInTimeWithItsSpansNumber() {
        faces().use { faces ->
            // A 2 MB line coloured as a minified JSON file is: a span every few characters, half a million of them,
            // and no tab. Each span looked for a tab to the line's end, so laying it out took minutes (160 s at 5 MB).
            val text = "{\"speed\":4.5,\"vary\":0.4} ".repeat(80_000)
            val tokens = IntArray(text.length / 4 * 3).also { t -> for (k in 0 until text.length / 4) { t[k * 3] = k * 4; t[k * 3 + 1] = k * 4 + 3; t[k * 3 + 2] = k % 3 } }
            var laid: LaidLine? = null
            val started = System.nanoTime()
            holdingLongLines {
                Thread { laid = LaidLine.lay(text, tokens, faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN) }.apply { isDaemon = true; start(); join(10_000) }
            }
            assertTrue(laid != null, "laid out in time with its spans, not their number times its length")
            println("2 MB in ${tokens.size / 3} spans laid out in ${(System.nanoTime() - started) / 1e6} ms")
            laid!!.use { assertEquals(text.length, it.column(it.width + 1f)) }
        }
    }

    @Test
    fun aLongColouredLineIsInPiecesAcrossItsSpansEachSpanDrawnApart() {
        faces().use { faces ->
            val text = "{\"speed\":4.5,\"vary\":0.4} ".repeat(1_000)
            val tokens = IntArray(text.length / 4 * 3).also { t -> for (k in 0 until text.length / 4) { t[k * 3] = k * 4; t[k * 3 + 1] = k * 4 + 3; t[k * 3 + 2] = k % 3 } }
            val styles = listOf(TokenStyle.PLAIN, TokenStyle(foreground = androidx.compose.ui.graphics.Color.Red), TokenStyle(foreground = androidx.compose.ui.graphics.Color.Blue))
            holdingLongLines { LaidLine.lay(text, tokens, faces, { styles[it] }, TokenStyle.PLAIN) }.use { laid ->
                // A run a piece, not a span: a few hundred characters each, as an uncoloured line's.
                assertTrue(laid.runs.size < text.length / 100, "${laid.runs.size} runs for ${tokens.size / 3} spans")
                // Each piece's parts are its spans and the plain text between them, in order, every column once.
                var at = 0
                for (run in laid.runs) laid.parts(run) { start, end, key ->
                    assertEquals(at, start)
                    val k = start / 4
                    assertEquals(if (start % 4 == 3 || start >= k * 4 + 3) -1 else k % 3, key, "column $start")
                    assertEquals(if (key < 0) TokenStyle.PLAIN else styles[key], if (key < 0) TokenStyle.PLAIN else laid.styleOf(key))
                    at = end
                }
                assertEquals(text.length, at)
                // Drawn, a piece is shaped with each part's glyphs apart, a part a colour.
                val run = laid.runs[laid.runs.size / 2]
                laid.showing(run.x, run.x + 1f)
                var parts = 0
                laid.parts(run) { _, _, _ -> parts++ }
                assertEquals(parts, laid.coloured(run)!!.parts!!.size)
            }
        }
    }

    /** [laid]'s pieces all shaped, as its own thread shapes them, taken into it as the view takes them. */
    private fun settled(laid: LaidLine): LaidLine {
        waitFor("the long line shaped", step = { laid.adopt() }) { !laid.pending }
        return laid
    }

    @Test
    fun placingALinesGlyphsGoesOverEachGlyphAndCharacterOnce() {
        faces().use { faces ->
            // Long enough that the shaper's float sums drift, which placing them without it must not walk back over.
            for (length in listOf(1_000, 4_000)) {
                val text = "x".repeat(length)
                faces.shape(text, bold = false, italic = false).use { shaped ->
                    // A glyph a character: each glyph placed once, then once in its cluster, and each character given its edge once.
                    assertEquals(3 * length, shaped.work, "work placing $length characters")
                    // The last character where its advances, summed exactly, put it.
                    assertEquals(shaped.coordAt(1).toDouble() * (length - 1), shaped.coordAt(length - 1).toDouble(), 0.01, "no drift")
                }
            }
        }
    }

    @Test
    fun aLongLineInPiecesIsLaidOutAsTheWholeLineIs() {
        faces().use { faces ->
            // Spaces, a run with none, tabs, characters the face lacks: every kind of place a piece can be cut.
            val text = ("let speed = 4.5; // 火花 sparks\t" + "x".repeat(700) + " é ").repeat(30)
            assertTrue(text.length > LaidLine.LONG_LINE)
            val tokens = intArrayOf()
            val whole = text.split('\t')
            settled(LaidLine.lay(text, tokens, faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN)).use { laid ->
                assertTrue(laid.runs.size > text.length / LaidLine.PIECE, "it is in pieces: ${laid.runs.size}")
                // Each tab-free stretch shaped whole, placed as the pieces place it.
                var at = 0
                for (part in whole) {
                    faces.shape(part, bold = false, italic = false).use { shaped ->
                        val left = laid.x(at)
                        for (k in 0..part.length step 37) assertEquals(left + shaped.coordAt(k), laid.x(at + k), 0.05f, "column ${at + k}")
                    }
                    at += part.length + 1
                }
                assertEquals(laid.x(text.length), laid.width, 0.01f)
                for (k in 0 until text.length step 101) assertEquals(k, laid.column(laid.x(k) + 0.2f), "a click by column $k")
            }
        }
    }

    @Test
    fun aVeryLongLineLaysOutAtOnceAndShapesWhatShowsBeforeTheRest() {
        faces().use { faces ->
            // 5 MB on one line: laying it out shapes none of it, showing a view's width shapes only that.
            val text = "{\"speed\":4.5,\"vary\":0.4,\"name\":\"a value\"} ".repeat(5_000_000 / 43)
            val laid = holdingLongLines {
                LaidLine.lay(text, intArrayOf(), faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN).also { laid ->
                    assertTrue(laid.runs.none { it.shaped != null }, "laying it out shaped none of it")
                    val far = laid.x(text.length / 2)
                    laid.showing(far, far + 1920f)
                    val shaped = laid.runs.filter { it.shaped != null }
                    assertTrue(shaped.isNotEmpty() && shaped.all { it.x + it.width > far && it.x < far + 1920f }, "what shows is shaped, and only that")
                }
            }
            laid.use {
                settled(it)
                assertTrue(it.runs.all { run -> run.shaped != null }, "the rest shaped on its own thread")
            }
        }
    }

    @Test
    fun aLongLineClosedWhileItsThreadShapesFreesEverything() {
        faces().use { faces ->
            val text = "word ".repeat(400_000)
            repeat(5) { LaidLine.lay(text, intArrayOf(), faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN).close() }
            // The faces close only once the lines' thread lets go of them: a line shaping as it closes waits for its piece.
            LaidLine.lay(text, intArrayOf(), faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN).use { settled(it) }
        }
    }


    @Test
    fun aClickOnALongLinesPieceNotShapedYetFindsTheColumnItsCaretDrawsAt() {
        faces().use { faces ->
            val text = "word ".repeat(400_000)
            LaidLine.lay(text, intArrayOf(), faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN).use { laid ->
                // Far along, where its own thread has not reached: the click and the caret agree.
                for (column in listOf(1_900_003, 1_950_077, 1_999_990)) assertEquals(column, laid.column(laid.x(column) + 0.2f), "column $column")
            }
        }
    }

    @Test
    fun aKeyIntoALongLineLaysOutOnlyThePieceItTouchesAndPlacesTheRestAsAWholeLayoutWould() {
        faces().use { faces ->
            val text = "{\"speed\":4.5,\"vary\":0.4,\"name\":\"a value\"} ".repeat(1_000)
            settled(LaidLine.lay(text, intArrayOf(), faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN)).use { before ->
                val column = text.length / 2 + 3
                val typed = text.substring(0, column) + "7" + text.substring(column)
                holdingLongLines { before.edited(typed, column, 0, 1, null)!! }.use { edited ->
                    // Every piece but the one typed into keeps what it was shaped as.
                    assertTrue(edited.runs.count { it.shaped == null } <= 2, "${edited.runs.count { it.shaped == null }} pieces to shape again")
                    edited.showingColumns(column - 1, column + 2)
                    settled(LaidLine.lay(typed, intArrayOf(), faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN)).use { whole ->
                        for (k in 0..typed.length step 97) assertEquals(whole.x(k), edited.x(k), 0.05f, "column $k")
                        assertEquals(whole.width, edited.width, 0.05f)
                    }
                }
            }
        }
    }

    @Test
    fun aKeyIntoALongLineMovesItsUnderlinesWithTheirWords() {
        faces().use { faces ->
            val text = "see link here ".repeat(1_000)
            val underlined = TokenStyle(foreground = androidx.compose.ui.graphics.Color.Blue, effect = TextEffect.UNDERLINE)
            val tokens = IntArray(3_000) { val at = it / 3 * 14 + 4; when (it % 3) { 0 -> at; 1 -> at + 4; else -> 1 } }
            fun marked(laid: LaidLine): Set<String> {
                val words = HashSet<String>()
                for (run in laid.runs) laid.parts(run) { start, end, key -> if (key == 1) words += laid.text.substring(start, end) }
                return words
            }
            LaidLine.lay(text, tokens, faces, { if (it == 1) underlined else TokenStyle.PLAIN }, TokenStyle.PLAIN).use { before ->
                assertEquals(setOf("link"), marked(before))
                val at = text.length / 2
                before.edited(text.substring(0, at) + "x" + text.substring(at), at, 0, 1, null)!!.use { typed ->
                    assertEquals(setOf("link"), marked(typed), "a letter typed")
                    typed.edited(text, at, 1, 0, null)!!.use { assertEquals(setOf("link"), marked(it), "and taken out") }
                    // A word and its spaces taken out: its span goes, the others keep theirs.
                    val word = typed.text.indexOf("link", at)
                    typed.edited(typed.text.removeRange(word, word + 5), word, 5, 0, null)!!.use { assertEquals(setOf("link"), marked(it), "a link taken out") }
                }
            }
        }
    }

    @Test
    fun aLongLineInNewColoursIsLaidOutAwayFromTheViewWhatShowsKeepingItsGlyphs() {
        faces().use { faces ->
            LineLayouts().use { layouts ->
                val text = "{\"speed\":4.5,\"vary\":0.4} ".repeat(1_000)
                val styles = listOf(TokenStyle.PLAIN, TokenStyle(foreground = androidx.compose.ui.graphics.Color.Red), TokenStyle(foreground = androidx.compose.ui.graphics.Color.Blue))
                fun tokens(key: Int) = IntArray(text.length / 4 * 3).also { t -> for (k in 0 until text.length / 4) { t[k * 3] = k * 4; t[k * 3 + 1] = k * 4 + 3; t[k * 3 + 2] = key } }
                val view = Thread.currentThread()
                val laidOn = java.util.concurrent.ConcurrentLinkedQueue<Thread>()
                fun lay(tokens: IntArray) = { laidOn += Thread.currentThread(); LaidLine.lay(text, tokens, faces, { styles[it] }, TokenStyle.PLAIN) }
                val ready = java.util.concurrent.Semaphore(0)
                layouts.progress = { ready.release() }
                val red = tokens(1)
                val before = settled(layouts.long(text, red, emptyList(), null, lay(red)))
                val shown = before.runs.size / 2
                before.showing(before.runs[shown].x, before.runs[shown].x + 1280f)
                // Read again in other colours: the line as it was draws until it is laid out in them on a thread of its own.
                val blue = tokens(2)
                holdingLongLines {
                    layouts.frame()
                    assertTrue(layouts.long(text, blue, emptyList(), null, lay(blue)) === before, "the line as it was draws meanwhile")
                    assertTrue(ready.tryAcquire(60, java.util.concurrent.TimeUnit.SECONDS), "laid out in its colours")
                    val after = layouts.long(text, blue, emptyList(), null, lay(blue))
                    assertTrue(after !== before && after.tokens === blue)
                    // Its own thread held, what it has shaped is what showed, given: the rest it shapes there.
                    after.adopt()
                    assertTrue(after.runs[shown].shaped != null, "what showed keeps its glyphs")
                    assertTrue(after.runs[0].shaped == null && after.runs.last().shaped == null, "what did not show is shaped on its own thread")
                }
                assertEquals(1, laidOn.count { it === view }, "laid out on the view's thread only as it first showed")
            }
        }
    }

    @Test
    fun aLongLineTypedIntoLeavesNoLayoutOfWhatItWas() {
        faces().use { faces ->
            LineLayouts().use { layouts ->
                var text = "word ".repeat(10_000)
                // A key a frame: each frame lays out the line as it now is; what it was goes once it is not drawn.
                repeat(20) {
                    layouts.frame()
                    text += "x"
                    val now = text
                    layouts.get(now, intArrayOf()) { LaidLine.lay(now, intArrayOf(), faces, { TokenStyle.PLAIN }, TokenStyle.PLAIN) }
                }
                assertTrue(layouts.held <= 3, "${layouts.held} layouts held")
            }
        }
    }

}

/**
 * Runs [block] with the long lines' [threads] held (by default the one that shapes them), so what is done is what the
 * view asked for alone; the threads go on after it.
 */
internal fun <T> holdingLongLines(vararg threads: WorkThread = arrayOf(LongLines.worker), block: () -> T): T {
    val held = java.util.concurrent.CountDownLatch(1)
    val holding = java.util.concurrent.CountDownLatch(threads.size)
    for (thread in threads) thread.execute {
        holding.countDown()
        held.await()
    }
    holding.await()
    return try {
        block()
    } finally {
        held.countDown()
    }
}
