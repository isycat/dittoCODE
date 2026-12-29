package ditto.ide.markdown

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import ditto.commonmark.node.Code
import ditto.commonmark.node.HtmlInline
import ditto.commonmark.node.Node
import ditto.commonmark.node.SoftLineBreak
import ditto.commonmark.node.Text
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.VsCodeThemes
import org.jetbrains.skia.Image
import java.awt.event.KeyEvent.VK_ESCAPE
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** GitHub's emoji codes (`:tada:`): read where GitHub reads them, and edited in place. */
class EmojisTest {
    /** What [text] reads as, its emoji as their characters. */
    private fun read(text: String): String = buildString {
        fun visit(node: Node) {
            when (node) {
                is Text -> append(node.literal)
                is Emoji -> append(node.characters)
                is Code -> append('`').append(node.literal).append('`')
                is SoftLineBreak -> append(' ')
                is HtmlInline -> append(node.literal)
                else -> generateSequence(node.firstChild) { it.next }.forEach(::visit)
            }
        }
        visit(Markdown.parse(text))
    }

    /** Each as GitHub's own HTML for it reads (12-22). */
    @Test
    fun codesAreReadWhereGitHubReadsThem() {
        val github = mapOf(
            "a :tada: b :+1: c :-1: :nope: :TADA:" to "a 🎉 b 👍 c 👎 :nope: :TADA:",
            "x:tada:" to "x:tada:", ":tada:y" to "🎉y", "x:tada: :rocket:" to "x:tada: :rocket:", ":rocket: x:tada:" to "🚀 x🎉",
            ":tada::rocket:" to "🎉🚀", "10:30:45 :rocket:" to "10:30:45 :rocket:", ":rocket: 10:30:45" to "🚀 10:30:45", "a:b :rocket:" to "a:b 🚀",
            "(:tada:) :tada:" to "(:tada:) :tada:", ":tada :rocket:" to ":tada 🚀", ":nope::rocket:" to ":nope:🚀", ":tada:: :rocket:" to "🎉: 🚀",
            "::tada:: :rocket:" to "::tada:: :rocket:", "&#58;tada:" to "🎉", "\\:tada: :tada\\:" to "🎉 🎉", "`:tada:` :tada:" to "`:tada:` 🎉",
            "**x**:tada:" to "x🎉", "<b>x</b>:tada:" to "<b>x</b>🎉", ":tada:\nb:tada:" to "🎉 b🎉", ":woman_technologist: :one: :england:" to "👩‍💻 1️⃣ 🏴󠁧󠁢󠁥󠁮󠁧󠁿",
            "http://a.b/:tada:/c" to "http://a.b/:tada:/c",
        )
        for ((text, reads) in github) assertEquals(reads, read(text), text)
    }

    @Test
    fun everyPieceKnowsWhereItStands() {
        val text = "- [ ] :tada: a &amp; \\* b :+1:c :heart:\n"
        val pieces = ArrayList<String>()
        fun visit(node: Node) {
            if (node is Text || node is Emoji) pieces += text.substring(startOf(node)!!, endOf(node)!!)
            generateSequence(node.firstChild) { it.next }.forEach(::visit)
        }
        visit(Markdown.parse(text))
        assertEquals(listOf("[ ] ", ":tada:", " a &amp; \\* b ", ":+1:", "c ", ":heart:"), pieces)
    }

    private fun pixels(image: Image): IntArray {
        val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
        return IntArray(bitmap.width * bitmap.height) { bitmap.getColor(it % bitmap.width, it / bitmap.width) }
    }

    @Test
    fun aCodeIsDrawnAsItsEmojiUntilTheCaretIsInIt() {
        val theme = VsCodeThemes.theme(VsCodeThemes.githubDark(), name = "GitHub Dark Default", source = "test")
        fun drawn(text: String, caret: Int?): IntArray {
            val editor = CodeEditor(text, MarkdownLanguage)
            return CodeScene(editor, theme, 500, 200, 1f, content = { focus: FocusRequester -> MarkdownLive(editor, theme, Modifier, focusRequester = focus) }).use { scene ->
                editor.selectOne(editor.buffer.placeOf(caret ?: 0))
                scene.frames(3)
                if (caret == null) scene.key(VK_ESCAPE)
                pixels(scene.render())
            }
        }
        val text = "Done :tada: and **:rocket:**\n"
        assertTrue(drawn(text, null).contentEquals(drawn("Done 🎉 and **🚀**\n", null)), "drawn as the emoji itself is")
        // The caret in the code: its source; the other stays an emoji.
        val inside = drawn(text, text.indexOf("tada"))
        assertTrue(!inside.contentEquals(drawn(text, 0)), "the code shows")
    }
}
