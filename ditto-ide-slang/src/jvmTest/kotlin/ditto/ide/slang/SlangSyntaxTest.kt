package ditto.ide.slang

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Slang source as the shader editor colours it. */
class SlangSyntaxTest {
    private fun kinds(text: String): List<Pair<SlangToken, String>> = SlangSyntax.spans(text).map { it.kind to text.substring(it.start, it.end) }

    @Test
    fun eachKindOfTokenIsFoundWhereItIs() {
        val text = """
            #define GLOW 1
            import render.material; // engine
            struct Glow { [Color] float4 tint; [Range(0.0, 10.0)] float strength; };
            /* a block
               comment */
            [shader("fragment")]
            float4 main() : SV_Target { return glow.tint * 2.5f + 0x1F + .5e-3; }
        """.trimIndent()
        assertEquals(
            listOf(
                SlangToken.PREPROCESSOR to "#define GLOW 1",
                SlangToken.KEYWORD to "import",
                SlangToken.COMMENT to "// engine",
                SlangToken.KEYWORD to "struct",
                SlangToken.ATTRIBUTE to "Color",
                SlangToken.TYPE to "float4",
                SlangToken.ATTRIBUTE to "Range",
                SlangToken.NUMBER to "0.0",
                SlangToken.NUMBER to "10.0",
                SlangToken.TYPE to "float",
                SlangToken.COMMENT to "/* a block\n   comment */",
                SlangToken.ATTRIBUTE to "shader",
                SlangToken.STRING to "\"fragment\"",
                SlangToken.TYPE to "float4",
                SlangToken.KEYWORD to "return",
                SlangToken.NUMBER to "2.5f",
                SlangToken.NUMBER to "0x1F",
                SlangToken.NUMBER to ".5e-3",
            ),
            kinds(text),
        )
    }

    @Test
    fun unfinishedCodeStillScansAndIndexingIsNoAttribute() {
        assertEquals(listOf(SlangToken.STRING to "\"open"), kinds("\"open"))
        assertEquals(listOf(SlangToken.COMMENT to "/* open"), kinds("/* open"))
        assertEquals(emptyList(), kinds("values[index]"), "an index is no attribute")
    }

    @Test
    fun theWordAtACaretIsTheNameAroundIt() {
        val text = "return glow.tint;"
        assertEquals("glow", SlangSyntax.wordAt(text, 9)?.let { text.substring(it.first, it.last + 1) })
        assertEquals("glow", SlangSyntax.wordAt(text, 11)?.let { text.substring(it.first, it.last + 1) }, "just after it")
        assertEquals("tint", SlangSyntax.wordAt(text, 16)?.let { text.substring(it.first, it.last + 1) }, "before the semicolon")
        assertNull(SlangSyntax.wordAt(text, 17), "past the semicolon, no word")
    }
}
