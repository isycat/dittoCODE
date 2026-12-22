package ditto.ide.yaml

import ditto.ide.bundledForTests
import ditto.ide.yaml.format.formatYaml
import ditto.ide.yaml.format.stringWidth
import kotlin.test.Test
import kotlin.test.assertEquals

/** YAML's lexer, formatter and string widths. The lexer's tokens are what the JFlex-generated Java lexer made before it was ported. */
class YamlPortTest {
    private fun tokens(text: String): String {
        val lexer = YamlLexer().apply {
            cleanMyState()
            reset(text, 0, text.length, 0)
        }
        return buildString {
            while (true) {
                val type = lexer.advance() ?: break
                append(type).append('@').append(lexer.tokenStart).append('-').append(lexer.tokenEnd).append(' ')
            }
        }.trim()
    }

    @Test
    fun lexerReadsKeysSequencesFlowAndBlockScalars() {
        assertEquals(
            "scalar key@0-1 :@1-2 whitespace@2-3 text@3-4 Eol@4-5 scalar key@5-6 :@6-7 whitespace@7-8 [@8-9 text@9-10 ,@10-11 whitespace@11-12 text@12-13 ]@13-14 Eol@14-15 -@15-16 whitespace@16-17 &@17-18 anchor@18-19 whitespace@19-20 *@20-21 alias@21-22 whitespace@22-23 tag@23-25 whitespace@25-26 scalar dstring@26-29 whitespace@29-30 scalar string@30-33 whitespace@33-34 comment@34-37 Eol@37-38 scalar key@38-39 :@39-40 whitespace@40-41 scalar list@41-42 block scalar EOL@42-43 indent@43-45 scalar list@45-47 block scalar EOL@47-48 indent@48-50 scalar list@50-52 Eol@52-53 ---@53-56 Eol@56-57",
            tokens("a: b\nk: [x, y]\n- &n *m !t \"q\" 'r' # c\ns: |\n  l1\n  l2\n---\n"),
        )
    }

    @Test
    fun formatterPrintsWithPrettiersLayout() {
        assertEquals("a: 1\nb: [x, y]\n", formatYaml("a:   1\nb: [ x,y ]\n", 2))
    }

    @Test
    fun widthsCountEmojiAndWideCharacters() {
        bundledForTests("yaml/emoji-regex.txt")
        assertEquals(4, stringWidth("a😀b"))
        assertEquals(1, stringWidth("©"))
        assertEquals(4, stringWidth("日本"))
        assertEquals(2, stringWidth("🇯\uDDF5".replace("\uDDF5", "🇵")))
        assertEquals(2, stringWidth("1️⃣"))
    }
}
