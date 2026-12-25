package ditto.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeScene
import ditto.ide.code.CodeView
import ditto.ide.code.Place
import ditto.ide.code.Themes
import org.jetbrains.skia.Bitmap
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

/** A completion's popup, open from when its offers are asked for. */
class CompletionPopupTest {
    /** The shared list draws a row again when its offer is another object: at every arrow, were they made at each asking. */
    @Test
    fun anOfferIsMadeOnce() {
        val offers = Offers(List(3) { CompletionItem("offer$it", "f", Color.White, "") })
        val first = offers.toList()
        assertEquals(listOf("offer0", "offer1", "offer2"), first.map { it.text })
        offers.forEachIndexed { index, offer -> assertSame(first[index], offer) }
    }

    @Test
    fun theOffersShowInTheFrameTheyCome() {
        val editor = CodeEditor("args.\n\n\n\n\n\n\n\n\n\n\n\n\n\n", ditto.ide.code.languages.KotlinLanguage)
        var layout by mutableStateOf<CodeLayoutInfo?>(null)
        var offers by mutableStateOf<List<CompletionItem>?>(null)
        CodeScene(editor, width = 700, height = 400, content = { focus ->
            CodeView(editor, Themes.DITTO_DARK, focusRequester = focus) { layout = it }
            layout?.let { at -> CompletionPopup(at, Place(0, 5), offers?.let { { CompletionList(it, 0) {} } }) }
        }).use { scene ->
            // The pixel in the popup's first row, right of its words.
            fun shown(): Int = scene.render().use { image ->
                val at = layout!!.caretRect(Place(0, 5))
                Bitmap.makeFromImage(image).use { it.getColor(at.left.toInt() + 300, at.bottom.toInt() + 16) }
            }
            repeat(3) { shown() }
            val empty = shown()
            assertEquals(empty, shown(), "nothing drawn while the offers are found")
            offers = List(20) { CompletionItem("offer$it", "f", Color.White, "") }
            assertNotEquals(empty, shown(), "the list in the next frame")
        }
    }

    /** Under the line where the window has room, else over it, and never on it. */
    @Test
    fun theOffersNeverCoverTheLine() {
        for ((line, over) in listOf(2 to false, 27 to true)) {
            val editor = CodeEditor(List(30) { "args." }.joinToString("\n"), ditto.ide.code.languages.KotlinLanguage)
            var layout by mutableStateOf<CodeLayoutInfo?>(null)
            var offers by mutableStateOf<List<CompletionItem>?>(null)
            CodeScene(editor, width = 700, height = 520, content = { focus ->
                CodeView(editor, Themes.DITTO_DARK, focusRequester = focus) { layout = it }
                layout?.let { at -> CompletionPopup(at, Place(line, 5), offers?.let { { CompletionList(it, 0) {} } }) }
            }).use { scene ->
                fun pixels() = scene.render().use { image -> Bitmap.makeFromImage(image).use { bits -> List(520) { bits.getColor(300, it) } } }
                repeat(3) { pixels() }
                val empty = pixels()
                offers = List(8) { CompletionItem("offer$it", "f", Color.White, "") }
                repeat(3) { pixels() }
                val with = pixels()
                val at = layout!!.caretRect(Place(line, 5))
                val rows = at.top.toInt()..<at.bottom.toInt()
                val drawn = (if (over) 0..<rows.first else rows.last + 1..<520).count { empty[it] != with[it] }
                assert(drawn > 8 * 32) { "line $line: $drawn rows of the box where it should be" }
                // Its shadow falls on the line, its ground doesn't.
                val ground = with[if (over) rows.first - 20 else rows.last + 60]
                assert(rows.none { with[it] == ground }) { "line $line is covered" }
            }
        }
    }
}
