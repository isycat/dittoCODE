package ditto.ide.code

import toolkit.files.filePath
import ditto.ide.slang.SlangDeclarationReader
import ditto.ide.slang.SlangIndex
import ditto.ide.markdown.MarkdownLanguage
import ditto.ide.yaml.YamlAnchors
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The edges of the languages' services: where completion stays shut, line ends, and comments toggled on odd lines. */
class LanguageServiceEdgesTest {
    @Test
    fun markdownCommentKeepsTrailingSpacesAndWrapsOnlyWholeComments() {
        val editor = CodeEditor("foo  \n", MarkdownLanguage)
        editor.selectOne(Place(0, 1))
        CodeActions.toggleComment(editor)
        assertEquals("<!-- foo -->  ", editor.buffer.line(0))
        CodeActions.toggleComment(editor)
        assertEquals("foo  ", editor.buffer.line(0))

        val two = CodeEditor("<!-- a --> x <!-- b -->\n", MarkdownLanguage)
        two.selectOne(Place(0, 1))
        CodeActions.toggleComment(two)
        assertEquals("<!-- <!-- a --> x <!-- b --> -->", two.buffer.line(0), "two comments on a line are not one to unwrap")
    }

    @Test
    fun slangCompletesNoNamesInCommentsOrStrings() {
        val text = "// uses the vec\nfloat4 f() { return \"str\"; } /* block */ int x;"
        val read = SlangDeclarationReader.read(text)
        assertTrue(read.inCommentOrString(text.indexOf("vec") + 3))
        assertTrue(read.inCommentOrString(text.indexOf('\n')), "at the end of a line comment")
        assertFalse(read.inCommentOrString(0), "before the comment")
        assertTrue(read.inCommentOrString(text.indexOf("str") + 2))
        assertFalse(read.inCommentOrString(text.indexOf("str") + 4), "past the closing quote")
        assertTrue(read.inCommentOrString(text.indexOf("block")))
        assertFalse(read.inCommentOrString(text.indexOf("int x")))
    }

    @Test
    fun aSlangModuleWithWindowsLineEndsIsFoundWhereTheEditorHasIt() {
        val dir = Files.createTempDirectory("slang")
        try {
            val module = dir.resolve("lighting.slang")
            module.writeText("// lights\r\n\r\nstruct Light\r\n{\r\n    float strength;\r\n};\r\n")
            val light = assertNotNull(SlangIndex(dir.filePath, emptyList()).declarations(module.filePath)?.symbols?.firstOrNull { it.name == "Light" })
            val editorText = "// lights\n\nstruct Light\n{\n    float strength;\n};\n"
            assertEquals(editorText.indexOf("Light"), light.at)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun yamlOffersAliasesOnlyAfterAnAliasStar() {
        val anchors = "a: &base 1\n"
        assertNotNull(YamlAnchors.offers("${anchors}b: *", anchors.length + 4))
        for (rest in listOf("# see *", "b: 2 * 3", "b: \"x *")) {
            val text = anchors + rest
            val star = text.lastIndexOf('*') + 1
            assertNull(YamlAnchors.offers(text, star), rest)
        }
    }
}
