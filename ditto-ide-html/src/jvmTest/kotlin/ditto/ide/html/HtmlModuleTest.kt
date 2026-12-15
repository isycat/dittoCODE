package ditto.ide.html

import ditto.ide.LanguageModule
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** HTML as its module reads it: found by extension, coloured by VS Code's grammars (its style and script by theirs), indented and folded as VS Code does. */
class HtmlModuleTest {
    val text = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
            <!-- The page's look. -->
            <style>
                body { color: red; margin: 0 }
            </style>
        </head>
        <body>
            <p class="intro">Hello &amp; welcome</p>
            <script>
                const answer = 42;
            </script>
        </body>
        </html>
    """.trimIndent()

    @Test
    fun aPageIsFoundByItsExtension() {
        assertSame(HtmlModule, LanguageModule.of(HtmlLanguage), "found on the class path, as a JVM finds modules")
        for (name in listOf("index.html", "a/page.htm", "doc.xhtml", "view.ejs")) assertSame(HtmlLanguage, Language.forFile(name), name)
    }

    private fun spans(text: String): Map<String, List<String>> {
        val lexer = HtmlLanguage.lexer()
        var state = lexer.start
        val spans = ArrayList<Pair<String, String>>()
        for (line in text.lines()) {
            val out = LineTokens()
            state = lexer.line(line, state, out)
            val data = out.toArray()
            for (i in data.indices step 3) spans += line.substring(data[i], data[i + 1]) to HighlightKey.byId(data[i + 2]).name
        }
        return spans.groupBy({ it.first }, { it.second })
    }

    @Test
    fun itIsColouredByVsCodesGrammarsWithItsStyleAndScript() {
        val kinds = spans(text)
        assertEquals("DEFAULT_METADATA+DEFAULT_IDENTIFIER+DEFAULT_CLASS_NAME", kinds["head"]?.toSet()?.single(), "a tag's name")
        assertEquals("DEFAULT_METADATA+DEFAULT_IDENTIFIER+DEFAULT_ATTRIBUTE", kinds["class"]?.toSet()?.single(), "an attribute")
        assertEquals("DEFAULT_METADATA+DEFAULT_STRING", kinds["intro"]?.toSet()?.single(), "its value")
        assertEquals("DEFAULT_CONSTANT+DEFAULT_ENTITY", kinds["amp"]?.toSet()?.single(), "an entity")
        assertEquals("DEFAULT_LINE_COMMENT+DEFAULT_BLOCK_COMMENT", kinds[" The page's look. "]?.toSet()?.single(), "a comment")
        assertEquals("DEFAULT_PREDEFINED_SYMBOL", kinds["color"]?.toSet()?.single(), "a property of the style, by CSS's grammar")
        assertEquals("DEFAULT_KEYWORD+DEFAULT_KEYWORD", kinds["const"]?.toSet()?.single(), "a keyword of the script, by JavaScript's grammar")
    }

    @Test
    fun itIndentsAfterAnElementLeftOpenAsVsCodeDoes() {
        assertTrue(HtmlLanguage.indentsAfter("<body>"))
        assertTrue(HtmlLanguage.indentsAfter("    <div class=\"a\">"))
        assertTrue(HtmlLanguage.indentsAfter("<!-- a comment"))
        assertFalse(HtmlLanguage.indentsAfter("<p>Hi</p>"), "closed on its line")
        assertFalse(HtmlLanguage.indentsAfter("<br>"), "a void element")
        assertFalse(HtmlLanguage.indentsAfter("<img src=\"a.png\"/>"), "closed by itself")
        assertFalse(HtmlLanguage.indentsAfter("<html lang=\"en\">"), "html, as VS Code leaves it")
    }

    @Test
    fun itFoldsByIndentationAndRegionMarkers() {
        val folds = HtmlLanguage.folding.regions(text).map { line(text, it.start) to line(text, it.end) }
        assertTrue(2 to 6 in folds && 8 to 12 in folds, "head and body: $folds")
        val marked = "<!-- #region intro -->\n<p>a</p>\n<!-- #endregion -->\n"
        assertEquals(listOf(0 to 2), HtmlLanguage.folding.regions(marked).map { line(marked, it.start) to line(marked, it.end) })
    }

    private fun line(text: String, offset: Int) = text.substring(0, offset).count { it == '\n' }
}
