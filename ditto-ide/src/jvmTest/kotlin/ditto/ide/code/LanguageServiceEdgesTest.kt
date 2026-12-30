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

    @Test
    fun yamlAliasesAreFoundWhereTheirLineSaysOneMayBe() {
        val text = "a: &base 1\nb: *base\nc: [*base, *base ]\nd: {k: *base}\ne: 2 * 3\n*base : x\nf: *no-such&*x\n"
        val buffer = TextBuffer(text)
        var found = 0
        for (offset in 0..text.length) {
            val place = buffer.placeOf(offset)
            val may = YamlAnchors.mayBeAt(buffer.line(place.line), place.column)
            if (YamlAnchors.aliasRange(text, offset) != null) {
                found++
                assertTrue(may, "an alias at $place")
            }
        }
        assertTrue(found > 20, "$found")
        for ((line, column) in listOf("plain text" to 5, "a: b" to 0, "a: 2 * 3" to 8, "x: *base" to 2)) assertFalse(YamlAnchors.mayBeAt(line, column), line)
    }

    @Test
    fun yamlAnchorsOnLargeFileOnlyLexThroughQueriedLine() {
        val head = "a: &base 1\nb: *base\n"
        val filler = "k: value\n".repeat(40_000) // > 256 KB
        val tail = "c: *base\n"
        val text = head + filler + tail
        val firstAlias = head.indexOf("base", startIndex = head.indexOf('*'))
        assertEquals(firstAlias until firstAlias + 4, YamlAnchors.aliasRange(text, firstAlias + 1))
        assertEquals("base", YamlAnchors.definitionAt(text, firstAlias + 1)?.name)
        assertEquals(listOf("base"), YamlAnchors.offers(head + "d: *\n" + filler, head.length + 4)?.second)

        val tailAlias = head.length + filler.length + 4
        assertEquals(tailAlias until tailAlias + 4, YamlAnchors.aliasRange(text, tailAlias + 1))
        assertEquals("base", YamlAnchors.definitionAt(text, tailAlias + 1)?.name)
    }
}
