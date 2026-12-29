package ditto.ide.html

import com.isycat.editormodule.ui.DocumentMode
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentPanel
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.ProjectFindState
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeScene
import ditto.ide.code.onUi
import org.jetbrains.skia.Bitmap
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A page's Source, Split and Preview. What the web engine draws is the toolkit's to test (toolkit-webview). */
class HtmlPreviewTest {
    private val directory = Files.createTempDirectory("ditto-html-preview")
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
    })

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private fun open(name: String, text: String): CodeDocument = assertNotNull(documents.openFile(directory.resolve(name).also { it.writeText(text) }.filePath))

    @Test
    fun aPageOpensInItsSourceWithItsPreviewAClickAway() {
        val modes = assertNotNull(open("index.html", "<p>Hello").modes)
        assertEquals(DocumentMode.Source, modes.mode)
        assertEquals("Preview", modes.preview?.name)
        assertNull(open("view.ejs", "<p><%= name %>").modes, "a template is no page yet")
    }

    @Test
    fun aLinkedPageOpensAsThePageItWasClickedInShows() {
        val index = open("index.html", "<a href=next.html>next</a>")
        val modes = assertNotNull(index.modes)
        fun follow(name: String): CodeDocument {
            if (!Files.exists(directory.resolve(name))) directory.resolve(name).writeText("<p>Hello")
            documents.followFrom(index, "file://" + directory.resolve(name).toUri().path)
            return documents.documents.single { it.name == name }
        }

        modes.choose(DocumentMode.View(modes.preview!!))
        val next = assertNotNull(follow("next.html").modes)
        assertEquals<DocumentMode>(DocumentMode.View(next.preview!!), next.mode)

        next.choose(DocumentMode.Source)
        follow("next.html")
        assertEquals(DocumentMode.Source, next.mode, "a page open already keeps its view")

        modes.choose(DocumentMode.Split)
        assertEquals(DocumentMode.Split, follow("beside.html").modes?.mode)
        assertNull(follow("page.css").modes, "a file that is no page opens as it does")
    }

    @Test
    fun aLinkToAFileIsItsPathAndAnyOtherItself() {
        assertEquals("/w/site/a%20page.html#top", linkOf("file:///w/site/a%20page.html#top"))
        assertEquals("D:/w/next.html", linkOf("file:///D:/w/next.html"))
        assertEquals("/w/c%2B%2B.html", linkOf("file:///w/c++.html"))
        assertEquals("https://example.org/?q=a+b", linkOf("https://example.org/?q=a+b"))
    }

    /** The page beside its source, followed as it is typed: drawn where a system has its web engine, so where asked for alone. */
    @Test
    @EnabledIfSystemProperty(named = "ditto.ide.captures", matches = ".+")
    fun thePageStandsBesideItsSourceAndFollowsIt() {
        directory.resolve("page.css").writeText("body { font: 16px sans-serif; margin: 24px; background: #f4f1ea; color: #223 } h1 { color: #0a5ad6 } .card { background: white; border-radius: 12px; padding: 16px; box-shadow: 0 2px 10px #0003 }")
        val document = open(
            "index.html",
            "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n    <link rel=\"stylesheet\" href=\"page.css\">\n</head>\n<body>\n    <h1>Hello</h1>\n    <div class=\"card\">\n        <p>A page <a href=\"next.html\">with a link</a>.</p>\n" +
                "        <select><option>One</option><option>Two</option></select>\n        <button>Press</button>\n    </div>\n</body>\n</html>\n",
        )
        CodeScene(document.editor, width = 1100, height = 520, content = { CodeDocumentPanel(documents, document) }).use { scene ->
            fun colour(x: Int, y: Int) = Bitmap.makeFromImage(scene.render()).use { it.getColor(x, y) and 0xFFFFFF }
            // WebView2's Windows colour profile can round a CSS channel by 1 (e.g. #e0ffe0 -> #dffee0).
            fun close(got: Int, want: Int) = listOf(16, 8, 0).all { s -> kotlin.math.abs(((got ushr s) and 0xFF) - ((want ushr s) and 0xFF)) <= 2 }
            fun save(name: String) = scene.save(scene.render(), Path.of(System.getProperty("ditto.ide.captures")).createDirectories().resolve("html-$name.png"))
            save("source")
            onUi { document.modes!!.choose(DocumentMode.Split) }
            scene.renderUntil("the page", limitSeconds = 30) { close(colour(1080, 480), 0xF4F1EA) }
            save("split")
            onUi { CodeActions.type(document.editor, "<style>body { background: #e0ffe0 !important }</style>") }
            scene.renderUntil("the page as typed", limitSeconds = 30) { close(colour(1080, 480), 0xE0FFE0) }
            onUi { document.modes!!.choose(DocumentMode.View(document.modes!!.preview!!)) }
            scene.renderUntil("the page alone", limitSeconds = 30) { close(colour(100, 480), 0xE0FFE0) }
            save("preview")
        }
    }
}
