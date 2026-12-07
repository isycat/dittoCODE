package ditto.ide.code

import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Parameter-name hints in a drawn code view (IDE-07): the text stands further across after each, and carets and clicks still go by columns. */
class HintsInViewTest {
    private val source = "fun go() {\n    launch(4.5f, true, \"on\")\n}\n"
    private val hints = listOf(CodeHint(Place(1, 11), "speed:"), CodeHint(Place(1, 17), "loop:"), CodeHint(Place(1, 23), "label:"))

    private fun scene(editor: CodeEditor, hints: List<CodeHint>, holder: Array<CodeLayoutInfo?>) = CodeScene(editor, Themes.MOONSHINE_DARK, width = 600, height = 200, content = { focus ->
        CodeView(editor, Themes.MOONSHINE_DARK, hints = androidx.compose.runtime.remember { anchoredHints(hints) }, focusRequester = focus) { holder[0] = it }
    })

    @Test fun textAfterHintsIsFurtherAcrossAndCaretsAndClicksGoByColumns() {
        val plain = arrayOfNulls<CodeLayoutInfo>(1)
        val hinted = arrayOfNulls<CodeLayoutInfo>(1)
        val a = CodeEditor(source, Language.forFile("x.kt"))
        val b = CodeEditor(source, Language.forFile("x.kt"))
        scene(a, emptyList(), plain).use { bare ->
            scene(b, hints, hinted).use { scene ->
                bare.render()
                val image = scene.render()
                CodeScene.captures?.let { scene.save(image, it.resolve("parameter-hints.png")) }
                val before = plain[0]!!
                val after = hinted[0]!!
                // Before the first argument nothing moves; each place after a hint is further across than without.
                assertEquals(before.caretRect(Place(1, 10)).left, after.caretRect(Place(1, 10)).left, 0.01f)
                var last = 0f
                for (column in listOf(11, 17, 23)) {
                    val moved = after.caretRect(Place(1, column)).left - before.caretRect(Place(1, column)).left
                    assertTrue(moved > last + 10f, "column $column is further across by ${moved}px, more than the hint before it (${last}px)")
                    last = moved
                }
                // A click on a caret's place puts the caret on that column.
                for (column in 0..source.lines()[1].length) {
                    val rect = after.caretRect(Place(1, column))
                    assertEquals(Place(1, column), after.placeAt(Offset(rect.left + 0.5f, (rect.top + rect.bottom) / 2)), "a click at column $column")
                }
            }
        }
    }

    @Test fun wrappedRowsHoldTheirHintsWithinTheView() {
        val holder = arrayOfNulls<CodeLayoutInfo>(1)
        val editor = CodeEditor("fun go() {\n    launch(4.5f, true, \"on\")\n}\n", Language.forFile("x.kt"))
        editor.wrap = true
        CodeScene(editor, Themes.MOONSHINE_DARK, width = 330, height = 200, content = { focus ->
            CodeView(editor, Themes.MOONSHINE_DARK, hints = androidx.compose.runtime.remember { anchoredHints(hints) }, focusRequester = focus) { holder[0] = it }
        }).use { scene ->
            scene.render()
            val image = scene.render()
            CodeScene.captures?.let { scene.save(image, it.resolve("parameter-hints-wrapped.png")) }
            val layout = holder[0]!!
            for (column in 0..editor.buffer.line(1).length) {
                val rect = layout.caretRect(Place(1, column))
                assertTrue(rect.right <= 330f, "column $column is within the view: ${rect.right}")
            }
            val rows = editor.rows as Rows
            assertTrue(rows.total > 3, "the hinted line wraps: ${rows.total} rows")
        }
    }
}
