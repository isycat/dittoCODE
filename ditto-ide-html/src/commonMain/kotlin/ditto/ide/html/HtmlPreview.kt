package ditto.ide.html

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.isycat.editormodule.ui.DocumentMode
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentView
import ditto.ide.CodeDocuments
import ditto.ide.LocalCodePanel
import toolkit.text.loc
import toolkit.ui.Icons
import toolkit.web.WebView

/** The page a file is, as it is typed: drawn by the system's own web engine, with what it names loaded from beside the file. */
internal class HtmlPreviewView(private val document: CodeDocument) : CodeDocumentView {
    override val name: String get() = "Preview".loc
    override val icon get() = Icons.Eye
    override val tip: String get() = "See the page, as a browser shows it".loc

    @Composable
    override fun Content(modifier: Modifier) {
        val panel = LocalCodePanel.current
        // Read the revision so every change shows.
        document.editor.revision
        WebView(document.file, document.editor.text, modifier) { link -> panel.documents.followFrom(document, link) }
    }
}

/**
 * Follows the link to [address] clicked in [document]'s page: another page opens as this one shows, alone or beside its
 * source, as a browser goes from page to page. One open already keeps the view the person left it in.
 */
internal fun CodeDocuments.followFrom(document: CodeDocument, address: String) {
    val open = documents.toSet()
    val modes = follow(document, linkOf(address))?.takeIf { it !in open }?.modes ?: return
    val page = modes.preview as? HtmlPreviewView ?: return
    modes.choose(if (document.modes?.mode == DocumentMode.Split) DocumentMode.Split else DocumentMode.View(page))
}

/** The engine's [address] of a link as a document's link is written: a file's its path, any other as it is. */
internal fun linkOf(address: String): String {
    if (!address.startsWith("file:///")) return address
    val path = address.removePrefix("file://")
    // A Windows path's drive follows a slash in an address (file:///D:/w/page.html). A plus is itself there, not a space.
    return (if (DRIVE.containsMatchIn(path)) path.drop(1) else path).replace("+", "%2B")
}

private val DRIVE = Regex("^/[A-Za-z]:/")
