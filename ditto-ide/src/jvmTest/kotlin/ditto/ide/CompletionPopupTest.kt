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

/** A completion's popup, open from when its offers are asked for. */
class CompletionPopupTest {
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
}
