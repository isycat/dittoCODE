package ditto.ide.code

import ditto.ide.markdown.MarkdownLinks

import ditto.ide.slang.SlangLanguage
import java.awt.event.KeyEvent.CTRL_DOWN_MASK
import java.awt.event.KeyEvent.SHIFT_DOWN_MASK
import java.awt.event.KeyEvent.VK_DOWN
import java.awt.event.KeyEvent.VK_END
import java.awt.event.KeyEvent.VK_ENTER
import java.awt.event.KeyEvent.VK_HOME
import java.awt.event.KeyEvent.VK_Z
import androidx.compose.ui.graphics.toArgb
import java.nio.file.Path
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The code view: drawn off the screen, typed into and clicked as the editor's window does. */
class CodeViewTest {
    // A long shader of the engine's, kept among the IDE's own test files.
    private val shader = checkNotNull(CodeViewTest::class.java.getResource("/slang/foliage_material.slang")) { "the test shader" }.readText()

    /**
     * A 5 MB file of one line, as a minified file or a log is: it opens, scrolls and jumps to its end, wrapped and not,
     * with the long lines' thread held, so the view draws on what it shapes itself of what it shows (it shaped the whole
     * line as it opened, 2.8 s, and wrapped it drew nothing). Its times, beside the same text in short lines, are
     * printed, not asserted: what a frame costs here is mostly the software rasteriser, and the gate's machine is shared.
     */
    @Test
    fun aFiveMegabyteLineOpensScrollsAndDrawsShapingOnlyWhatShows() {
        val text = "{\"speed\":4.5,\"vary\":0.4,\"name\":\"a value\"} ".repeat(5_000_000 / 43)
        val lines = text.chunked(150).joinToString("\n")
        class Measured(val open: Double, val median: Double, val slowest: Double)
        fun measure(text: String, wrap: Boolean, check: Boolean): Measured {
            val editor = CodeEditor(text, Language.PLAIN).also { it.wrap = wrap }
            val started = System.nanoTime()
            return CodeScene(editor, width = 1280, height = 800).use { scene ->
                val open = (System.nanoTime() - started) / 1e6
                val frames = DoubleArray(80) { i ->
                    // Scrolling down, across, and a jump to the end and back now and then.
                    when {
                        i % 20 == 10 -> scene.key(VK_END, CTRL_DOWN_MASK)
                        i % 20 == 11 -> scene.key(VK_HOME, CTRL_DOWN_MASK)
                        wrap -> scene.wheel(40f)
                        else -> editor.scrollX = (i % 20) * 40_000f
                    }
                    val at = System.nanoTime()
                    scene.render()
                    (System.nanoTime() - at) / 1e6
                }.sorted()
                if (check) {
                    // The text draws: a line of 5 MB drew nothing at all once wrapped (its one run too wide to draw).
                    editor.selectOne(Place(0, text.length / 2))
                    editor.reveal()
                    val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(scene.render())
                    val background = bitmap.getColor(1270, 790)
                    val inked = (0 until 760 step 3).sumOf { y -> (80 until 1200 step 3).count { x -> bitmap.getColor(x, y) != background } }
                    assertTrue(inked > 2_000, "the text shows, wrap $wrap: $inked points inked")
                    scene.key(VK_END, CTRL_DOWN_MASK)
                    scene.render()
                    val rect = scene.layout.caretRect(editor.primary.caret)
                    assertEquals(editor.primary.caret, scene.layout.placeAt(androidx.compose.ui.geometry.Offset(rect.left + 1f, rect.center.y)), "where the caret draws is where a click puts it")
                }
                Measured(open, frames[40], frames.last())
            }.also { editor.close() }
        }
        // The first view a process draws loads its classes and fonts: not what is measured.
        CodeScene(CodeEditor("{}", Language.PLAIN), width = 1280, height = 800).use { it.render() }
        for (wrap in listOf(false, true)) {
            val long = holdingLongLines { measure(text, wrap, check = true) }
            val short = measure(lines, wrap, check = false)
            println("5 MB, wrap $wrap: one line opens in ${long.open} ms, frames ${long.median} ms median, ${long.slowest} ms slowest; in short lines ${short.open} ms, ${short.median} ms, ${short.slowest} ms")
        }
    }

    /**
     * A 5 MB JSON file of one line opens, scrolls and is typed into, wrapped and not, with every long-line thread held:
     * the view's thread neither reads its colours nor wraps it (the JSON lexer read it whole on the view's thread,
     * 0.9 s, and wrapping it took 100 ms more), it draws the line plain meanwhile, and once the threads go on, its
     * colours and rows come by themselves. Each step's time, beside the same text in short lines, is printed.
     */
    @Test
    fun aFiveMegabyteJsonLineIsReadAndWrappedAwayFromTheViewsThread() {
        val text = "{\"speed\":4.5,\"vary\":0.4,\"name\":\"a value\"} ".repeat(5_000_000 / 43)
        val lines = text.chunked(150).joinToString("\n")
        class Measured(val open: Double, val median: Double, val slowest: Double, val typed: Double)
        fun measure(text: String, wrap: Boolean, long: Boolean): Measured {
            val editor = CodeEditor(text, ditto.ide.code.languages.JsonLanguage).also { it.wrap = wrap }
            val started = System.nanoTime()
            return CodeScene(editor, width = 1280, height = 800).use { scene ->
                val open = (System.nanoTime() - started) / 1e6
                fun timed(step: () -> Unit): Double {
                    val at = System.nanoTime()
                    step()
                    return (System.nanoTime() - at) / 1e6
                }
                // In lines, its folds (tens of thousands) found first: frames and keys cost as much with them as without.
                if (!long) scene.renderUntil("the folds found") { editor.folds.all.isNotEmpty() }
                val frames = DoubleArray(60) { i ->
                    timed {
                        when {
                            i % 20 == 10 -> scene.key(VK_END, CTRL_DOWN_MASK)
                            i % 20 == 11 -> scene.key(VK_HOME, CTRL_DOWN_MASK)
                            wrap -> scene.wheel(40f)
                            else -> editor.scrollX = (i % 20) * 40_000f
                        }
                        scene.render()
                    }
                }.sorted()
                // A character typed in the middle, and a quote at the end: each re-reads and re-wraps its line.
                editor.selectOne(if (long) Place(0, text.length / 2) else Place(editor.buffer.lineCount / 2, 10))
                editor.reveal()
                scene.render()
                val typed = maxOf(timed { scene.type("7"); scene.render() }, timed { scene.key(VK_END, CTRL_DOWN_MASK); scene.type("\""); scene.render() })
                if (long) {
                    assertEquals(0L, editor.highlighter.linesRead, "the view's thread read none of the long line")
                    assertTrue(editor.highlighter.readingLongLine, "it is read on a thread of its own")
                    val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(scene.render())
                    val background = bitmap.getColor(1270, 790)
                    val inked = (0 until 760 step 3).sumOf { y -> (80 until 1200 step 3).count { x -> bitmap.getColor(x, y) != background } }
                    assertTrue(inked > 2_000, "the line draws, plain, while it is read, wrap $wrap: $inked points inked")
                }
                Measured(open, frames[30], frames.last(), typed)
            }.also { editor.close() }
        }
        CodeScene(CodeEditor("{}", ditto.ide.code.languages.JsonLanguage), width = 1280, height = 800).use { it.render() }
        for (wrap in listOf(false, true)) {
            val long = holdingLongLines(LongLines.worker, LongLines.reader, LongLines.wrapper) { measure(text, wrap, long = true) }
            val short = measure(lines, wrap, long = false)
            println("5 MB JSON, wrap $wrap: one line opens in ${long.open} ms, frames ${long.median} ms median, ${long.slowest} ms slowest, a key ${long.typed} ms; in short lines ${short.open} ms, ${short.median} ms, ${short.slowest} ms, ${short.typed} ms")
        }
        // Once the threads go on, the line's colours and rows come to the view by themselves.
        val editor = CodeEditor(text, ditto.ide.code.languages.JsonLanguage).also { it.wrap = true }
        CodeScene(editor, width = 1280, height = 800).use { scene ->
            scene.renderUntil("the long line read") { editor.highlighter.caughtUp }
            assertTrue(editor.highlighter.tokens(0).size > 1_000_000, "coloured")
            val rows = ((editor.rows as BlockRows).base as FoldRows).base as WrapRows
            val wrapped = WrapRows.wrap(text, rows.width, 0)
            scene.renderUntil("the long line wrapped") { rows.breaks(0).contentEquals(wrapped) }
            // A key typed into the coloured line, and the frames until its colours and rows stand again.
            editor.selectOne(Place(0, text.length / 2))
            editor.reveal()
            scene.render()
            val steps = ArrayList<Double>()
            var at = System.nanoTime()
            scene.type("7")
            scene.render()
            steps += (System.nanoTime() - at) / 1e6
            scene.renderUntil("the key's line read again") {
                steps += (System.nanoTime() - at) / 1e6
                at = System.nanoTime()
                editor.highlighter.caughtUp
            }
            println("5 MB JSON, coloured: a key and the frames after it ${steps.map { "%.0f".format(it) }} ms")
        }
        editor.close()
    }

    /**
     * A long line is laid out in pieces of a few hundred characters across its tokens' spans, not a span a token (a
     * minified file's line has a million): each span still draws in its own colour, as the same text does in a short line.
     */
    @Test
    fun aLongColouredLineDrawsEachSpanInItsColourAsAShortLineDoes() {
        val unit = "{\"speed\":4.5,\"vary\":0.4,\"name\":\"a value\",\"on\":true} "
        fun picture(text: String): org.jetbrains.skia.Bitmap {
            val editor = CodeEditor(text, ditto.ide.code.languages.JsonLanguage)
            // Drawn plain first, its colours read on the long lines' thread after, as in a file that opens: the line is
            // then laid out in them on a thread of its own ([LineLayouts]) and drawn coloured from the frame after that.
            val opened = holdingLongLines(LongLines.reader) { CodeScene(editor, width = 1000, height = 200) }
            return opened.use { scene ->
                scene.renderUntil("coloured") { editor.highlighter.caughtUp && editor.highlighter.tokens(0).isNotEmpty() }
                scene.render().close()
                LongLines.layer.submit {}.await()
                org.jetbrains.skia.Bitmap.makeFromImage(scene.render())
            }.also { editor.close() }
        }
        val long = picture(unit.repeat(LaidLine.LONG_LINE / unit.length + 40))
        val short = picture(unit.repeat(40))
        // The first row, its colours counted: the same in both, and more than one.
        val colours = HashMap<Int, Int>()
        var differ = 0
        val row = 0 until 24
        for (y in row) for (x in 0 until 1000) {
            val a = long.getColor(x, y)
            if (a != short.getColor(x, y)) differ++
            colours.merge(a, 1, Int::plus)
        }
        assertTrue(colours.count { it.value > 40 } >= 4, "several colours show: ${colours.size}")
        assertTrue(differ < 1000 * 24 / 200, "the long line draws as the short one does: $differ points differ")
    }

    @Test
    fun markdownWrapsAtTheViewsWidthAndCaretsAndClicksAgree() {
        val paragraph = (1..40).joinToString(" ") { "word$it" }
        val editor = CodeEditor("# Notes\n\n$paragraph\n\nend\n", ditto.ide.markdown.MarkdownLanguage)
        CodeScene(editor, width = 700, height = 400).use { scene ->
            val image = scene.render()
            CodeScene.captures?.let { scene.save(image, it.resolve("code-view-markdown-wrapped.png")) }
            // The view's rows, folds over the wrapped rows under them.
            val rows = editor.rows as Rows
            assertTrue(((rows as? BlockRows)?.base as? FoldRows)?.base is WrapRows, "Markdown wraps")
            assertTrue(rows.breaks(2).size >= 2, "the paragraph takes several rows: ${rows.breaks(2).toList()}")
            assertEquals(rows.rowOf(2) + rows.breaks(2).size + 1, rows.rowOf(3))
            // A place on the paragraph's third row: where the caret draws is where a click there puts it.
            val place = Place(2, rows.breaks(2)[1] + 3)
            val rect = scene.layout.caretRect(place)
            val lineHeight = rect.height
            assertEquals((rows.rowOf(2) + 2) * lineHeight - editor.scrollY, rect.top, 0.01f)
            assertEquals(place, scene.layout.placeAt(androidx.compose.ui.geometry.Offset(rect.left + 1f, rect.center.y)))
            // Alt+Z turns it off: one row a line again.
            scene.key(VK_Z, java.awt.event.KeyEvent.ALT_DOWN_MASK)
            scene.render()
            assertTrue(((editor.rows as? BlockRows)?.base as? FoldRows)?.base is LineRows)
        }
    }

    @Test
    fun aFoldedLineWrapsAsTheLinesRoundItAndCaretsAndClicksAgreeOnIt() {
        val paragraph = "Read the [guide](https://example.com/a/rather/long/address/to/fold/away) first, then " + (1..40).joinToString(" ") { "word$it" }
        val editor = CodeEditor("# Notes\n\n$paragraph\n\nend\n", ditto.ide.markdown.MarkdownLanguage)
        CodeScene(editor, width = 520, height = 400).use { scene ->
            // The link's address folds as the folds are found, as IntelliJ folds it at first.
            scene.renderUntil("the link's address folded") { editor.folds.all.any { it.collapsed } }
            val fold = editor.folds.all.single { it.collapsed }
            var image = scene.render()
            CodeScene.captures?.let { scene.save(image, it.resolve("code-view-folded-wrapped.png")) }
            val rows = (editor.rows as BlockRows).base as FoldRows
            val folded = kotlin.test.assertNotNull(rows.folded(2))
            assertTrue(folded.breaks.size >= 2, "the folded line wraps: ${folded.breaks.toList()}")
            kotlin.test.assertEquals(rows.rowOf(2) + folded.breaks.size + 2, rows.rowOf(4), "the rows after it follow its own")
            // Every place shown on it: where the caret draws is where a click there puts it, and each row stays within the view.
            for (column in 0..paragraph.length) {
                if (column > fold.start.column && column < fold.end.column) continue
                val place = Place(2, column)
                val rect = scene.layout.caretRect(place)
                assertTrue(rect.left < 520f, "column $column shows within the view, at ${rect.left}")
                assertEquals(place, scene.layout.placeAt(androidx.compose.ui.geometry.Offset(rect.left + 1f, rect.center.y)), "column $column")
            }
            // Down from the heading reaches the folded line's rows in turn, as from any wrapped line's.
            editor.selectOne(Place(2, 0))
            scene.key(VK_DOWN)
            assertEquals(1, rows.segmentOf(editor.primary.caret), "the folded line's second row")
        }
    }

    @Test
    fun aProblemTheHighlighterUnderlinesSaysWhatItIsAndItsTickShowsAtOnceAndGoesToIt() {
        val editor = CodeEditor((1..200).joinToString("\n") { "val name$it = missing$it" }, ditto.ide.code.languages.KotlinLanguage)
        // Underlined by the highlighter, as under a JetBrains scheme, not by the view.
        val problem = CodeMark(Place(150, 12), Place(150, 22), error = true, message = "Unresolved reference 'missing151'.", underlined = false)
        CodeScene(editor, marks = listOf(problem), width = 700, height = 300).use { scene ->
            scene.render()
            val view = scene.layout as CodeViewState
            // Its tick: a hand, and its words drawn by the next frame, with no wait, left of the scrollbar.
            // Line 151 of 200, three quarters down the track the ticks share (the view less 2 pixels), at its middle.
            val tick = 150f / 200f * (300f - 2f) + 1f
            scene.move(696f, tick)
            scene.render()
            scene.render()
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Hand, view.pointerIcon)
            assertEquals(problem.message, view.problemTip?.text)
            val shown = assertNotNull(view.tipShownAt, "shown at once")
            assertTrue(shown.right <= 700f - CodeViewState.SCROLLBAR, "left of the scrollbar")
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("problem-tip-stripe.png")) }
            // A click on it goes to the problem's start, and its line comes into sight.
            scene.click(696f, tick)
            scene.render()
            assertEquals(listOf(problem.start to problem.start), editor.selections.map { it.anchor to it.caret })
            val word = scene.layout.caretRect(Place(150, 15))
            assertTrue(word.top in 0f..300f, "the problem in sight")
            // On the name the highlighter underlines: its words, under the line, once the pointer has rested there for
            // the tooltip delay, and not before (a tip is laid out only in a frame after it is due).
            val rested = scene.time
            scene.move(word.left, word.center.y)
            scene.render()
            assertEquals(problem.message, view.problemTip?.text)
            assertEquals(null, view.tipShownAt, "not before the tooltip delay")
            scene.renderUntil("the problem's words under its line") { view.tipShownAt != null }
            assertTrue(scene.time - rested >= 300_000_000, "after the delay")
            val below = assertNotNull(view.tipShownAt)
            assertEquals(word.bottom, below.top)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("problem-tip-code.png")) }
        }
    }

    @Test
    fun aProblemIsToldOverEachOfItsCharactersWhole() {
        val editor = CodeEditor("val name = 1", ditto.ide.code.languages.KotlinLanguage)
        val problem = CodeMark(Place(0, 4), Place(0, 8), error = true, message = "wrong")
        lateinit var layout: CodeLayoutInfo
        CodeScene(editor, width = 700, height = 300, content = { focus ->
            CodeView(editor, Themes.DITTO_DARK, marks = anchoredMarks(listOf(problem)), focusRequester = focus, inspect = { _, _ -> ditto.ide.Inspection(declaration = "the name") }) { layout = it }
        }).use { scene ->
            scene.render()
            val view = layout as CodeViewState
            val from = view.caretRect(Place(0, 4))
            val to = view.caretRect(Place(0, 8))
            fun told(x: Float): String? {
                scene.move(x, from.center.y)
                scene.render()
                return view.problemTip?.text
            }
            assertEquals(null, told(from.left - 1), "before it")
            assertEquals("wrong", told(from.left + 1), "its first character's left edge")
            assertEquals("wrong", told(to.left - 1), "its last character's right half")
            assertEquals(null, view.resting, "what the name is gives way to it")
            assertEquals(null, told(to.left + 1), "after it")
        }
    }

    @Test
    fun whatANameIsIsAskedForHalfwayThroughTheRestAndShowsAsItEnds() {
        val editor = CodeEditor("val name = 1", ditto.ide.code.languages.KotlinLanguage)
        lateinit var layout: CodeLayoutInfo
        lateinit var scene: CodeScene
        var asked = -1L
        // An answer that takes 100 ms, as a slow language server's: within the second half of the rest.
        val answer: suspend (Selection, Boolean) -> ditto.ide.Inspection? = { _, _ -> asked = scene.time; kotlinx.coroutines.delay(100); ditto.ide.Inspection(declaration = "the name") }
        scene = CodeScene(editor, width = 700, height = 300, content = { focus ->
            CodeView(editor, Themes.DITTO_DARK, focusRequester = focus, inspect = answer) { layout = it }
        })
        scene.use {
            scene.render()
            val view = layout as CodeViewState
            val word = layout.caretRect(Place(0, 5))
            val rested = scene.time
            scene.move(word.left, word.center.y)
            scene.renderUntil("what the name is") { view.tipShownAt != null }
            assertTrue(asked - rested in 150_000_000L..200_000_000L, "asked halfway through the rest: ${(asked - rested) / 1_000_000} ms")
            assertTrue(scene.time - rested in 300_000_000L..360_000_000L, "shown as the rest ends: ${(scene.time - rested) / 1_000_000} ms")
        }
    }

    @Test
    fun whatInspectShowedIsNotToldAgainUntilThePointerMoves() {
        val editor = CodeEditor("val name = 1\n\n\n\n\n\n\n\n", ditto.ide.code.languages.KotlinLanguage)
        lateinit var layout: CodeLayoutInfo
        lateinit var inspecting: ditto.ide.InspectState
        CodeScene(editor, width = 700, height = 300, content = { focus ->
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            inspecting = androidx.compose.runtime.remember { ditto.ide.InspectState(editor, scope) { ditto.ide.Inspection(type = "Int") } }
            CodeView(editor, Themes.DITTO_DARK, focusRequester = focus, inspect = { _, _ -> ditto.ide.Inspection(type = "Int") }, inspecting = inspecting) { layout = it }
        }).use { scene ->
            scene.render()
            val view = layout as CodeViewState
            val word = layout.caretRect(Place(0, 5))
            scene.click(word.left, word.center.y)
            onUi { inspecting.show() }
            scene.renderUntil("inspected") { inspecting.shown != null && view.tipShownAt != null }
            onUi { inspecting.close() }
            // A layout that changes under the pointer says again where it is.
            repeat(2) {
                scene.move(word.left, word.center.y)
                scene.frames(30)
            }
            assertEquals(null, view.tipShownAt)
            scene.move(word.left + 1, word.center.y)
            scene.renderUntil("told of as the pointer moves") { view.tipShownAt != null }
        }
    }

    @Test
    fun aClickOnWhereANameIsDeclaredGoesThereAndLeavesTheCaret() {
        val editor = CodeEditor("val name = 1\n\n\n\n\n\n\n\n", ditto.ide.code.languages.KotlinLanguage)
        val goneTo = ArrayList<Place>()
        lateinit var layout: CodeLayoutInfo
        CodeScene(editor, width = 700, height = 300, content = { focus ->
            CodeView(editor, Themes.DITTO_DARK, focusRequester = focus, onGoTo = { goneTo += it }, inspect = { _, _ -> ditto.ide.Inspection(type = "Int", place = "game · Use.kt") }) { layout = it }
        }).use { scene ->
            scene.render()
            val view = layout as CodeViewState
            val word = layout.caretRect(Place(0, 5))
            scene.move(word.left, word.center.y)
            scene.renderUntil("what the name is") { view.tipShownAt != null }
            val shown = assertNotNull(view.tipShownAt)
            // On its type, nothing; on its last line, the place.
            scene.click(shown.left + 20, shown.top + 14)
            assertEquals(emptyList<Place>(), goneTo)
            assertEquals(Place(0, 0), editor.primary.caret, "a press on it is not one on the text under it")
            scene.click(shown.left + 20, shown.bottom - 14)
            scene.frames(3)
            assertEquals(listOf(Place(0, 4)), goneTo)
            assertEquals(null, view.tipShownAt, "put away")
        }
    }

    @Test
    fun ctrlHeldOverAMarkdownLinkShowsItWholeAsALinkWithTheHand() {
        val text = "Read [the docs](https://example.com) now.\n"
        val editor = CodeEditor(text, ditto.ide.markdown.MarkdownLanguage)
        val goneTo = ArrayList<Place>()
        lateinit var layout: CodeLayoutInfo
        CodeScene(editor, width = 700, height = 200, content = { focus ->
            CodeView(editor, Themes.DITTO_DARK, focusRequester = focus, onGoTo = { goneTo += it }, linkAt = { place ->
                MarkdownLinks.rangeAt(editor.buffer.line(place.line), place.column)?.let { Place(place.line, it.first) to Place(place.line, it.last + 1) }
            }) { layout = it }
        }).use { scene ->
            scene.render()
            val view = layout as CodeViewState
            scene.press(java.awt.event.KeyEvent.VK_CONTROL, java.awt.event.InputEvent.CTRL_DOWN_MASK)
            // On the `[`, which is no name: the whole link, with the hand.
            val bracket = view.caretRect(Place(0, 5))
            scene.move(bracket.left + 2f, bracket.center.y, ctrl = true)
            scene.render()
            assertEquals(Place(0, 5) to Place(0, 36), view.link)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Hand, view.pointerIcon)
            val shown = scene.render()
            CodeScene.captures?.let { scene.save(shown, it.resolve("ctrl-link-markdown-source.png")) }
            // On plain text: none.
            val plain = view.caretRect(Place(0, 37))
            scene.move(plain.left + 2f, plain.center.y, ctrl = true)
            scene.render()
            assertEquals(null, view.link)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Text, view.pointerIcon)
            // Back on it, Ctrl let go: none.
            scene.move(bracket.left + 2f, bracket.center.y, ctrl = true)
            scene.render()
            assertEquals(Place(0, 5) to Place(0, 36), view.link)
            scene.release(java.awt.event.KeyEvent.VK_CONTROL)
            scene.render()
            assertEquals(null, view.link)
            // The link looked different from the text at rest: the theme's link style, or an underline.
            val gone = scene.render()
            val a = org.jetbrains.skia.Bitmap.makeFromImage(shown)
            val b = org.jetbrains.skia.Bitmap.makeFromImage(gone)
            val from = view.caretRect(Place(0, 5)).left.toInt()
            val to = view.caretRect(Place(0, 36)).left.toInt()
            val changed = (0 until a.width).count { x -> (0 until a.height).any { y -> a.getColor(x, y) != b.getColor(x, y) } }
            assertTrue(changed >= (to - from) / 2, "the link looks different while Ctrl is held: $changed columns changed")
        }
    }

    @Test
    fun ctrlHeldOverANameAClickGoesFromShowsItAsALinkAndAClickGoesThere() {
        val editor = CodeEditor("val name1 = other\n", ditto.ide.code.languages.KotlinLanguage)
        val goneTo = ArrayList<Place>()
        lateinit var layout: CodeLayoutInfo
        CodeScene(editor, width = 700, height = 200, content = { focus ->
            // Only `name1`, from column 4, goes anywhere.
            CodeView(editor, Themes.DITTO_DARK, focusRequester = focus, onGoTo = { goneTo += it }, linkable = { it == Place(0, 4) }) { layout = it }
        }).use { scene ->
            scene.render()
            val view = layout as CodeViewState
            val name = view.caretRect(Place(0, 6))
            // No Ctrl: the I-beam, no link.
            scene.move(name.left, name.center.y)
            scene.render()
            assertEquals(null, view.link)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Text, view.pointerIcon)
            // Ctrl pressed with the pointer still: the name is a link, with the hand, as IntelliJ shows one.
            scene.press(java.awt.event.KeyEvent.VK_CONTROL, java.awt.event.InputEvent.CTRL_DOWN_MASK)
            scene.renderUntil("the name shown as a link") { view.link != null }
            assertEquals(Place(0, 4) to Place(0, 9), view.link)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Hand, view.pointerIcon)
            if (editor.colouredByKeys) {
                val tokens = editor.highlighter.tokens(0)
                assertTrue((tokens.indices step 3).any { tokens[it] <= 4 && tokens[it + 1] >= 9 && ditto.ide.code.languages.Links.CTRL_CLICKABLE.name in HighlightKey.byId(tokens[it + 2]).name }, "the theme's link style over the name")
            }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ctrl-link.png")) }
            // Onto a name that goes nowhere, Ctrl held: no link, the I-beam.
            val other = view.caretRect(Place(0, 14))
            scene.move(other.left, other.center.y, ctrl = true)
            scene.render()
            assertEquals(null, view.link)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Text, view.pointerIcon)
            // Back on the name, then Ctrl let go: the link goes.
            scene.move(name.left, name.center.y, ctrl = true)
            scene.renderUntil("the link again") { view.link != null }
            scene.release(java.awt.event.KeyEvent.VK_CONTROL)
            scene.render()
            assertEquals(null, view.link)
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Text, view.pointerIcon)
            // A Ctrl+click goes from where it is.
            scene.drag(androidx.compose.ui.geometry.Offset(name.left, name.center.y), ctrl = true)
            assertEquals(listOf(Place(0, 6)), goneTo)
        }
    }

    @Test
    fun thePointerIsAnArrowOffTheCodeAndAProblemSaysWhatItIsWhereItRests() {
        val editor = CodeEditor((1..200).joinToString("\n") { "val name$it = missing$it" }, ditto.ide.code.languages.KotlinLanguage)
        val problem = CodeMark(Place(0, 12), Place(0, 20), error = true, message = "Unresolved reference 'missing1'.")
        CodeScene(editor, marks = listOf(problem), width = 700, height = 300).use { scene ->
            scene.render()
            val view = scene.layout as CodeViewState
            val word = scene.layout.caretRect(Place(0, 15))
            // On the underlined name: an I-beam, and the problem's words.
            scene.move(word.left, word.center.y)
            scene.render()
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Text, view.pointerIcon)
            assertEquals(problem.message, view.problemTip?.text)
            // Past the line's end: nothing said; there, nothing is written either.
            scene.move(650f, word.center.y)
            scene.render()
            assertEquals(null, view.problemTip)
            // Over the gutter and the scrollbar: an arrow, as IntelliJ's; on the scrollbar's tick, which a click goes to,
            // a hand and the problem's words.
            scene.move(4f, word.center.y)
            scene.render()
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Default, view.pointerIcon)
            scene.move(696f, 150f)
            scene.render()
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Default, view.pointerIcon)
            scene.move(696f, 1f)
            scene.render()
            assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Hand, view.pointerIcon)
            assertEquals(problem.message, view.problemTip?.text)
            // Over a fold's chevron, which a click works: a hand.
            val folded = CodeEditor("fun a() {\n    val x = 1\n}\n", ditto.ide.code.languages.KotlinLanguage)
            CodeScene(folded, width = 700, height = 300).use { other ->
                // Its folds found, off the interface's thread, by the Kotlin compiler's parser.
                other.renderUntil("the function's fold") { folded.folds.all.isNotEmpty() }
                val otherView = other.layout as CodeViewState
                val row = other.layout.caretRect(Place(0, 0))
                other.move(otherView.gutterWidth - CodeViewState.GUTTER_GAP / 2f, row.center.y)
                other.render()
                assertEquals(androidx.compose.ui.input.pointer.PointerIcon.Hand, otherView.pointerIcon)
            }
        }
    }

    @Test
    fun theCaretsLineIsLitUnderEveryWordAsIntelliJLightsIt() {
        // isycat on dittoCODE's background, as the code editors show it by default: plain text's background is the
        // code area's, which the caret's line lies over (IntelliJ's IterationState: CARET_ROW over SYNTAX).
        val isycat = JetBrainsSchemes.load(Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/themes/isycat.icls"))
        val theme = isycat.onBackground(Themes.DITTO_DARK.palette.background)
        val editor = CodeEditor("package ditto.ide.code\n\nval answer = 42\n", ditto.ide.code.languages.KotlinLanguage)
        CodeScene(editor, theme, width = 700, height = 200).use { scene ->
            // The caret after the line's words, out of the way of what is measured.
            val length = "package ditto.ide.code".length
            editor.selectOne(Place(0, length))
            var image = scene.render()
            repeat(30) { if (!editor.highlighter.caughtUp) image = scene.render() }
            val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
            val start = scene.layout.caretRect(Place(0, 0))
            val end = scene.layout.caretRect(Place(0, length))
            // Along the top of the line, above every glyph, across all its words: the caret line's colour throughout.
            val y = start.top.toInt() + 1
            val lit = theme.palette.caretRow.toArgb()
            val off = (start.left.toInt() + 1 until end.left.toInt() - 2).filter { bitmap.getColor(it, y) != lit }
            assertTrue(off.isEmpty(), "the caret's line is cut at ${off.size} pixels, from x ${off.firstOrNull()}")
        }
    }

    @Test
    fun aMarkOverSeveralWordsIsOneUnbrokenBackground() {
        // isycat, whose identifier-under-caret colour is a background: a mark over a whole statement, words and spaces.
        val isycat = JetBrainsSchemes.load(Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/themes/isycat.icls"))
        val theme = isycat.onBackground(Themes.DITTO_DARK.palette.background)
        val text = "package ditto.ide.code\n\nval answer = 42 + 7 * 3\n"
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        CodeScene(editor, theme, width = 700, height = 200).use { scene ->
            editor.selectOne(Place(0, 0))
            repeat(30) { if (!editor.highlighter.caughtUp) scene.render() }
            val start = text.indexOf("val answer")
            val end = text.indexOf("\n", start)
            editor.markOver(ditto.ide.code.kotlin.KotlinOccurrenceMarks.byLine(text, listOf(ditto.ide.code.kotlin.KotlinOccurrence(start, end, false))))
            val image = scene.render()
            val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
            val from = scene.layout.caretRect(Place(2, 0))
            val to = scene.layout.caretRect(Place(2, end - start))
            // Along the top of the row, above every glyph: the mark's one colour throughout, no lighter seam between words.
            val y = from.top.toInt() + 1
            val colours = (from.left.toInt() + 2 until to.left.toInt() - 2).map { bitmap.getColor(it, y) }.toSet()
            assertEquals(1, colours.size, "the mark's background is broken: ${colours.map { Integer.toHexString(it) }}")
        }
    }

    @Test
    fun keysTypedReachTheTextAndUndoTakesThemBack() {
        val editor = CodeEditor("float a;\nfloat b;\n", SlangLanguage)
        CodeScene(editor).use { scene ->
            scene.key(VK_DOWN)
            scene.key(VK_END)
            scene.type(" // two")
            scene.key(VK_ENTER, char = '\n')
            scene.type("int c;")
            scene.render()
            assertEquals("float a;\nfloat b; // two\nint c;\n", editor.text)
            // Undo takes back the last word typed.
            scene.key(VK_Z, CTRL_DOWN_MASK)
            assertEquals("float a;\nfloat b; // two\nint \n", editor.text)
            scene.key(VK_HOME, CTRL_DOWN_MASK or SHIFT_DOWN_MASK)
            assertEquals(Place.START, editor.primary.caret)
        }
    }

    /** Letters of 13 in lines 22 high, a gutter 56 wide and the code 8 after it; the gutter is a digit wider for each digit past 999. */
    @Test
    fun codeStandsAsTheDesignHasIt() {
        fun measured(lines: Int): List<Float> = CodeScene(CodeEditor("\n".repeat(lines - 1), Language.PLAIN)).use { scene ->
            scene.render()
            (scene.layout as CodeViewState).run { listOf(lineHeight, gutterWidth, textLeft, faces.cell) }
        }
        assertEquals(13f, DEFAULT_FONT.size)
        assertEquals(listOf(22f, 56f, 64f), measured(999).take(3))
        // A digit wider for each digit more: 7.8 in JetBrains Mono, less in Windows' own.
        for ((lines, more) in listOf(1_000 to 1, 10_000 to 2)) measured(lines).let { assertEquals(kotlin.math.ceil(56f + more * it[3]), it[1], "$lines lines") }
    }

    @Test
    fun aClickPutsTheCaretWhereItLands() {
        val editor = CodeEditor(shader, SlangLanguage)
        CodeScene(editor).use { scene ->
            val state = CodeViewState(editor)
            scene.render()
            // The fourth line, a little in: the caret lands on a character there.
            scene.click(200f, 3.5f * DEFAULT_FONT.lineSpacing)
            scene.render()
            assertEquals(3, editor.primary.caret.line)
            assertTrue(editor.primary.caret.column > 0)
            state.hashCode()
        }
    }

    @Test
    fun aLineRevealedBeforeTheImportsFoldStaysInSightOnceTheyDo() {
        // A file's imports fold a moment after it opens, its regions read off the interface's thread. A line asked
        // for before then (an element chosen on an interface's picture) is still the one in sight after.
        val found = java.util.concurrent.CountDownLatch(1)
        val language = object : Language("slow-kotlin", "Kotlin read slowly") {
            override fun lexer() = ditto.ide.code.languages.KotlinLanguage.lexer()
            override val folding = FoldingProvider { text -> found.await(); ditto.ide.code.kotlin.KotlinFolding.regions(text) }
        }
        val imports = (1..40).joinToString("\n") { "import a.b.Thing$it" }
        val body = (1..120).joinToString("\n") { "val line$it = $it" }
        val editor = CodeEditor("package p\n\n$imports\n\n$body\n", language)
        CodeScene(editor, width = 900, height = 400).use { scene ->
            scene.render()
            val target = Place(2 + 40 + 1 + 80, 4)
            editor.selectOne(target, target)
            editor.reveal(centre = true)
            scene.render()
            found.countDown()
            scene.renderUntil("the imports folded") { editor.folds.all.any { it.collapsed } }
            scene.render()
            val rect = scene.layout.caretRect(target)
            assertTrue(rect.top >= 0f && rect.bottom <= 400f, "the line asked for is in sight: its caret at ${rect.top}")
        }
    }

    @Test
    fun aShaderLooksAsItShould() {
        val editor = CodeEditor(shader, SlangLanguage)
        CodeScene(editor, marks = listOf(CodeMark(Place(6, 4), Place(6, 10), error = true, message = "undefined identifier 'x'"))).use { scene ->
            editor.selectOne(Place(8, 4), Place(10, 12))
            val image = scene.render()
            CodeScene.captures?.let { scene.save(image, it.resolve("code-view-slang.png")) }
            scene.wheel(5f)
            val scrolled = scene.render()
            CodeScene.captures?.let { scene.save(scrolled, it.resolve("code-view-slang-scrolled.png")) }
            assertTrue(editor.scrollY > 0f, "the wheel scrolls")
        }
    }
}
