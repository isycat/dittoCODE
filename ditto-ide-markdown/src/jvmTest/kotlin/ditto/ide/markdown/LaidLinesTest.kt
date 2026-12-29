package ditto.ide.markdown

import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import ditto.ide.code.OffScreenScene
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** [LaidLines] breaks a text where laying out all of it does, whatever was typed before, and lays out little of it at a key. */
class LaidLinesTest {
    private val density = Density(1f)
    private val measurer: TextMeasurer = run {
        lateinit var fonts: FontFamily.Resolver
        OffScreenScene(10, 10) { fonts = LocalFontFamilyResolver.current }.use { it.render() }
        TextMeasurer(fonts, density, LayoutDirection.Ltr, cacheSize = 0)
    }
    private val style = TextStyle(fontSize = 14.sp)

    /** A piece of a text: its characters, their style, and whether it is an inline object. */
    private class Piece(val text: String, val span: SpanStyle?, val placeholder: Placeholder? = null)

    private class Input(val text: AnnotatedString, val placeholders: List<AnnotatedString.Range<Placeholder>>)

    private val styles = listOf(null, null, null, SpanStyle(fontWeight = FontWeight.Bold), SpanStyle(fontStyle = FontStyle.Italic), SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp))

    private fun Random.word(): String = String(CharArray(nextInt(1, 12)) { LETTERS.random(this) })

    private fun Random.piece(): Piece = when (nextInt(12)) {
        0 -> Piece("https://" + List(nextInt(1, 9)) { word() }.joinToString("/") + " ", null)
        1 -> Piece("\n", null)
        2 -> Piece("\uFFFC", null, Placeholder(nextInt(4, 60).sp, nextInt(4, 30).sp, PlaceholderVerticalAlign.AboveBaseline))
        3 -> Piece(List(nextInt(5, 40)) { word() }.joinToString(""), styles.random(this))
        4 -> Piece("  ", null)
        else -> Piece(List(nextInt(1, 7)) { word() }.joinToString(" ", postfix = " "), styles.random(this))
    }

    private fun input(pieces: List<Piece>): Input {
        val placeholders = ArrayList<AnnotatedString.Range<Placeholder>>()
        val text = AnnotatedString.Builder().apply {
            for (piece in pieces) {
                val start = length
                append(piece.text)
                piece.span?.let { addStyle(it, start, length) }
                piece.placeholder?.let { placeholders += AnnotatedString.Range(it, start, length) }
            }
        }.toAnnotatedString()
        return Input(text, placeholders)
    }

    private fun layOut(): LayOut = { part, held, wrap ->
        measurer.measure(part, style, softWrap = wrap != null, placeholders = held, constraints = if (wrap != null) Constraints(maxWidth = wrap.coerceAtLeast(1)) else Constraints())
    }

    private fun kept(text: AnnotatedString): (Int) -> Boolean = { at -> at in 1 until text.length && text[at - 1] == '/' && !text[at].isWhitespace() }

    private fun breaks(input: Input): (Int) -> Boolean {
        val objects = input.placeholders.mapTo(HashSet()) { it.start }
        val kept = kept(input.text)
        return { at -> at == input.text.length || at > 0 && at - 1 !in objects && input.text[at - 1].isWhitespace() && input.text[at - 1] != '\n' && !kept(at) }
    }

    private fun setting(width: Int, indent: Int, wraps: Boolean) = LaidLines.Setting(style, emptyMap(), 1f, 1f, width, indent, wraps, wraps)

    /** The lines found by laying out all that follows, from the start and again from every break a browser would not make. */
    private fun whole(input: Input, width: Int, indent: Int, wraps: Boolean): List<Pair<Int, Int>> {
        val text = input.text
        val kept = kept(text)
        val breaks = breaks(input)
        val layOut = layOut()
        fun linesFrom(from: Int, room: Int): List<Pair<Int, Int>> {
            val laid = layOut(text.subSequence(from, text.length), input.placeholders.filter { it.start >= from }.map { it.copy(start = it.start - from, end = it.end - from) }, if (wraps) room else null)
            val lines = (0 until laid.lineCount).map { from + laid.getLineStart(it) to from + laid.getLineEnd(it, visibleEnd = false) }
            // The empty line after a line break that ends the text is said to start before the break, and a last line of
            // one inline object to end before it.
            return lines.mapIndexed { i, line -> (if (i > 0) maxOf(line.first, lines[i - 1].second) else line.first) to (if (i == lines.lastIndex) text.length else line.second) }
        }
        val lines = ArrayList<Pair<Int, Int>>()
        var laid = linesFrom(0, width - indent)
        var k = 0
        while (k < laid.size) {
            val (start, end) = laid[k]
            val next = laid.getOrNull(k + 1)?.first
            val held = end > start && text[end - 1] == '\n'
            if (next == null || held || !wraps || !kept(next)) {
                lines += start to if (held) end - 1 else end
                k++
                if (k == 1 && indent != 0 && next != null && wraps) {
                    laid = linesFrom(next, width)
                    k = 0
                }
                continue
            }
            val back = (next - 1 downTo start + 1).firstOrNull(breaks)
            val at = back ?: (next + 1..text.length).first { breaks(it) || text[it - 1] == '\n' }
            val newline = at > 0 && at < text.length && text[at - 1] == '\n'
            lines += start to if (newline) at - 1 else at
            if (at >= text.length) break
            laid = linesFrom(at, width)
            k = 0
        }
        return lines
    }

    @Test
    fun breaksAsTheWholeTextDoesAfterAnyEdit() {
        for (seed in 0 until 24) {
            val random = Random(seed)
            val width = random.nextInt(60, 700)
            val indent = listOf(0, 0, 24, -20).random(random)
            val wraps = seed % 8 != 0
            val lines = LaidLines()
            val pieces = MutableList(random.nextInt(1, 160)) { random.piece() }
            repeat(8) { step ->
                val input = input(pieces)
                lines.begin(setting(width, indent, wraps), input.text, input.placeholders)
                val found = lines.lines(kept(input.text), breaks(input), layOut())
                val expected = whole(input, width, indent, wraps)
                val other = expected.indices.firstOrNull { expected[it] != found.getOrNull(it) }
                if (other != null) fail("seed $seed, step $step, $width wide, indent $indent: line $other is ${expected[other]} \"${input.text.substring(expected[other].first, expected[other].second)}\", found ${found.getOrNull(other)}")
                assertEquals(expected.size, found.size)
                val at = random.nextInt(pieces.size)
                val piece = pieces[at]
                when (random.nextInt(6)) {
                    0 -> pieces.add(at, random.piece())
                    1 -> if (pieces.size > 1) pieces.removeAt(at)
                    2 -> pieces[at] = Piece(piece.text, styles.random(random), piece.placeholder)
                    3 -> if (piece.placeholder != null) pieces[at] = Piece(piece.text, null, Placeholder(random.nextInt(4, 90).sp, 9.sp, PlaceholderVerticalAlign.AboveBaseline))
                    else -> if (piece.placeholder == null) {
                        val place = random.nextInt(piece.text.length + 1)
                        pieces[at] = Piece(piece.text.substring(0, place) + "x /\nW".random(random) + piece.text.substring(place), piece.span)
                    }
                }
            }
        }
    }

    /** A line's own layout is taken over only where its text and styles are as they were. */
    @Test
    fun aLineIsTakenOverOnlyUnchanged() {
        val layOut = layOut()
        for (seed in 0 until 30) {
            val random = Random(seed)
            val lines = LaidLines()
            val pieces = MutableList(60) { random.piece() }
            var taken = 0
            repeat(8) {
                val input = input(pieces)
                lines.begin(setting(300, 0, true), input.text, input.placeholders)
                for ((start, end) in lines.lines(kept(input.text), breaks(input), layOut)) {
                    val held = input.placeholders.filter { it.start >= start && it.end <= end }.map { it.copy(start = it.start - start, end = it.end - start) }
                    val part = input.text.subSequence(start, end)
                    val known = lines.drawn(start, end)?.layout
                    if (known != null) {
                        taken++
                        assertEquals(part, known.layoutInput.text, "seed $seed")
                        assertEquals(held, known.layoutInput.placeholders, "seed $seed")
                    }
                    lines.keep(start, end, known ?: layOut(part, held, null), 0)
                }
                pieces[random.nextInt(pieces.size)] = random.piece()
            }
            assertTrue(taken > 0)
        }
    }

    @Test
    fun aKeyInALongTextLaysOutLittle() {
        val random = Random(1)
        val pieces = MutableList(700) { random.piece() }
        val lines = LaidLines()
        fun lay(): Int {
            val input = input(pieces)
            val before = lines.parts
            lines.begin(setting(700, 0, true), input.text, input.placeholders)
            lines.lines(kept(input.text), breaks(input), layOut())
            return lines.parts - before
        }
        val first = lay()
        pieces.add(300, Piece("x", null))
        val key = lay()
        assertTrue(key in 1..3, "$key parts laid out at a key, $first at first")
        assertEquals(0, lay(), "nothing changed")
    }

    @Test
    fun unwrappedTextSplitsOnNewlinesWithoutShaping() {
        val lines = LaidLines()
        for (raw in listOf("", "single line", "one\ntwo\nthree", "trailing\n", "\n\n")) {
            val text = AnnotatedString(raw)
            val before = lines.parts
            lines.begin(setting(800, 0, wraps = false), text, emptyList())
            val found = lines.lines(null, { false }, layOut())
            assertEquals(before, lines.parts, "unwrapped text should not invoke Skia shaping for '$raw'")
            assertEquals(whole(Input(text, emptyList()), 800, 0, wraps = false), found, "splits for '$raw'")
        }
    }

    private companion object {
        /**
         * What words are made of. Letters the font lacks stand among them but on a Mac, where the same letters beside one
         * come out a few pixels wider or narrower by where a layout starts, all of the text laid out at once as well.
         */
        val LETTERS = "abcdefghijklmnopqrstuvwxyzAVTo.,-é" + if (System.getProperty("os.name").startsWith("Mac")) "" else "日ש"
    }
}
