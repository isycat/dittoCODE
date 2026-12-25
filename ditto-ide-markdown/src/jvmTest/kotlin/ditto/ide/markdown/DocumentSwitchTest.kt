package ditto.ide.markdown

import com.isycat.editormodule.ui.DocumentMode
import ditto.ide.code.onUi
import org.jetbrains.skia.Bitmap
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The switch over a document: which of its ways shows, at the top right of its pane, taking nothing from the text. */
class DocumentSwitchTest {
    private val text = "# Trees\n\nOak and fir.\n"

    @Test
    fun itFloatsOverTheTextAndEachOfItsNamesShowsItsWay() = markdownInProgram(text) { scene, document, _ ->
        val modes = document.modes!!
        fun shows(mode: DocumentMode, name: String) {
            scene.frames(20)
            assertEquals(mode, modes.mode, name)
            System.getProperty("ditto.ide.captures")?.let { scene.save(scene.render(), java.nio.file.Path.of(it).resolve("switch-$name.png")) }
        }
        val live = modes.order.first { it is DocumentMode.View && it.view.name == "Live" }
        val preview = DocumentMode.View(modes.preview!!)
        shows(live, "live")
        scene.click(SOURCE, Y)
        shows(DocumentMode.Source, "source")
        // The text has the keys, whichever way was pressed.
        scene.type("x")
        assertEquals("x$text", document.editor.text)
        scene.click(SPLIT, Y)
        shows(DocumentMode.Split, "split")
        // Beside a preview it stands over the source: half the width further left.
        scene.click(PREVIEW - 450f, Y)
        shows(preview, "preview")
        scene.click(LIVE, Y)
        shows(live, "live-again")
        scene.type("y")
        assertEquals("xy$text", document.editor.text)
    }

    @Test
    fun itTakesNoHeightAndIsFaintUntilPointedAt() = markdownInProgram(text) { scene, document, _ ->
        onUi { document.modes!!.choose(DocumentMode.Source) }
        scene.frames(20)
        fun brightest(): Int = Bitmap.makeFromImage(scene.render()).let { map -> (700 until 880).maxOf { x -> (12 until 46).maxOf { y -> map.getColor(x, y) and 0xFF } } }
        val resting = brightest()
        scene.move(SOURCE, Y)
        scene.frames(30)
        val pointed = brightest()
        assertTrue(pointed > resting + 60, "$resting at rest, $pointed under the pointer")
        // The text starts at the top of the pane.
        val picture = Bitmap.makeFromImage(scene.render())
        assertTrue((0 until 24).any { y -> (60 until 160).any { x -> picture.getColor(x, y) != picture.getColor(400, y) } }, "the first line lies beside the switch")
    }

    @Test
    fun overTextItIsFainterThanBesideIt() {
        val long = "Oak and fir and birch stand along the whole of the road, and more of them each year beyond the last of the houses.\n\n"
        fun strength(text: String, way: String): Int {
            var seen = 0
            markdownInProgram(text) { scene, document, _ ->
                val modes = document.modes!!
                onUi {
                    modes.choose(when (way) {
                        "source" -> DocumentMode.Source
                        "split" -> DocumentMode.Split
                        else -> modes.order.first { it is DocumentMode.View && it.view.name.lowercase() == way }
                    })
                }
                scene.frames(60)
                Thread.sleep(450)
                scene.frames(30)
                System.getProperty("ditto.ide.captures")?.let { scene.save(scene.render(), java.nio.file.Path.of(it).resolve("over-$way-${text.length}.png")) }
                // The outline along the switch's top, where no text stands.
                val map = Bitmap.makeFromImage(scene.render())
                val across = if (way == "split") 240 until 410 else 690 until 860
                seen = (11..13).maxOf { y -> across.map { x -> map.getColor(x, y) and 0xFF }.sorted()[across.count() / 2] }
            }
            return seen
        }
        for (way in listOf("live", "source", "split", "preview")) {
            val beside = strength("# Trees\n\nOak.\n", way)
            val over = strength((if (way == "live" || way == "preview") "" else "# Trees\n\n") + long.repeat(8), way)
            assertTrue(over < beside - 3, "$way: $over over text, $beside beside it")
        }
    }

    @Test
    fun eachNameSaysWhatItShowsUnderThePointer() = markdownInProgram(text) { scene, _, _ ->
        // Under the switch, over the empty foot of the heading's line and the text after it.
        fun under(): List<Int> = Bitmap.makeFromImage(scene.render()).let { map -> (52 until 84).flatMap { y -> (560 until 880).map { x -> map.getColor(x, y) } } }
        for ((x, name) in listOf(LIVE to "live", SOURCE to "source", SPLIT to "split", PREVIEW to "preview")) {
            scene.move(100f, 400f)
            scene.frames(30)
            val without = under()
            scene.move(x - 1, Y)
            scene.move(x, Y)
            scene.renderUntil("$name's tip", limitSeconds = 10) { under().zip(without).count { (a, b) -> a != b } > 1000 }
            System.getProperty("ditto.ide.captures")?.let { scene.save(scene.render(), java.nio.file.Path.of(it).resolve("switch-tip-$name.png")) }
        }
    }

    private companion object {
        const val LIVE = 664f
        const val SOURCE = 715f
        const val SPLIT = 773f
        const val PREVIEW = 830f
        const val Y = 29f
    }
}
