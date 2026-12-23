package ditto.ide.markdown

import ditto.ide.code.VsCodeThemes
import ditto.commonmark.node.ListBlock
import ditto.commonmark.node.Node
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/**
 * The gaps between rendered Markdown's blocks are GitHub's: each one here was measured on GitHub's own rendering of
 * the sample (GitHub's HTML for the file, github-markdown-css 5.9.0, in Chromium), and none depends on a font.
 */
class MarkdownSpacingTest {
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources")
    private val green by lazy { VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null) }
    private val context by lazy { RenderContext(MarkdownLook.of(green), Page(green, null, {})) }
    private val sample by lazy { topBlocks(Markdown.parse(resources.resolve("markdown/sample.md").readText())) }

    @Test
    fun theSamplesTopBlocksStandAsFarApartAsOnGitHub() {
        // h1 p h2 ul ol ul(tasks) h3 pre pre pre blockquote h4 table hr h5 h6 p footnotes
        val github = listOf(0f, 16f, 24f, 16f, 16f, 16f, 24f, 16f, 16f, 16f, 16f, 24f, 16f, 24f, 24f, 24f, 16f, 16f)
        assertEquals(github, sample.indices.map { context.gapAbove(sample.getOrNull(it - 1), sample[it]) })
    }

    @Test
    fun itemsStandAQuarterEmApartAndNestedListsKeepNoGap() {
        val list = sample[3] as ListBlock
        val items = children(list)
        val inner = Nest(1, list.isTight, true, 1)
        // li + li: 0.25em of 16 px.
        assertEquals(listOf(0f, 4f, 4f), items.map { context.margins(it, inner).top })
        // The list in the second item: no margins (`ul ul`), so the next item is 4 px below its last.
        val nested = children(items[1]).last() as ListBlock
        assertEquals(Margins(0f, 0f), context.margins(nested, inner.copy(inItem = true)))
    }

    @Test
    fun aLooseListsParagraphsStandARemFromWhatIsAround() {
        val loose = topBlocks(Markdown.parse("- one\n\n- two\n\nafter\n"))
        val list = loose[0] as ListBlock
        assertEquals(16f, context.margins(children(list)[1], Nest(1, false, true, 1)).top)
        assertEquals(16f, context.gapAbove(loose[0], loose[1]))
    }

    @Test
    fun orderedListsNumberAsGitHubDoesByDepth() {
        assertEquals(listOf("1", "2", "10"), listOf(1, 2, 10).map { ordinal(it, 1) })
        assertEquals(listOf("i", "iv", "ix", "xiv", "mcmxcix"), listOf(1, 4, 9, 14, 1999).map { ordinal(it, 2) })
        assertEquals(listOf("a", "z", "aa", "ab"), listOf(1, 26, 27, 28).map { ordinal(it, 3) })
    }

    @Test
    fun textAndCodeAreSizedAsGitHubSetsThem() {
        val look = context.look
        assertEquals(16f, look.fontSize)
        assertEquals(24f, look.lineHeight)
        assertEquals(13.6f, look.codeFontSize, 1e-4f)
        // 13.6 x 1.45 = 19.72, kept as Blink keeps lengths, in 64ths.
        assertEquals(19.71875f, look.codeLineHeight)
    }

    @Test
    fun aFootnotesReferenceAndItsBackLinkPointAtEachOther() {
        val (definitionAt, definition) = footnoteTarget(sample, footnoteAnchor("1"))!!
        assertEquals(sample.lastIndex, definitionAt)
        assertEquals("1", (definition as ditto.commonmark.ext.footnotes.FootnoteDefinition).label)
        val (referenceAt, reference) = footnoteTarget(sample, referenceAnchor("1"))!!
        assertEquals(sample.lastIndex - 1, referenceAt)
        assertEquals("1", (reference as ditto.commonmark.ext.footnotes.FootnoteReference).label)
        assertEquals(null, footnoteTarget(sample, "https://example.com"))
    }

    private fun children(node: Node): List<Node> = generateSequence(node.firstChild) { it.next }.toList()
}
