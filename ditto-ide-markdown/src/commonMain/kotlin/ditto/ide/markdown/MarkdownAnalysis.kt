package ditto.ide.markdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.KeyEvent
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentMarks
import ditto.ide.LocalCodePanel
import ditto.ide.PlainAnalysis
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.Place

/** Markdown: its links followed with Ctrl+click and underlined whole under Ctrl, the bar over a selection. */
internal class MarkdownAnalysis(private val document: CodeDocument, private val documents: CodeDocuments, private val marks: DocumentMarks) : PlainAnalysis() {
    private val editor = document.editor
    private val notebook = MarkdownModule.notebook(document)

    @Composable
    override fun Run() {
        notebook.assist?.Run(marks)
    }

    // Completion in the blocks that run, once the document was (Notebook).
    override fun key(event: KeyEvent): Boolean = notebook.key(event)
    override fun typed(text: String) = notebook.typed(text)
    override val complete: () -> Unit get() = notebook::complete
    override val offered: List<String>? get() = notebook.assist?.completion?.open?.offers?.map { it.text }
    override fun closeCompletion() {
        notebook.assist?.completion?.close()
    }

    override val followLink: (Place) -> Unit get() = { place ->
        ditto.ide.markdown.MarkdownLinks.destinationAt(editor.buffer.line(place.line), place.column)?.let { documents.follow(document, it) }
    }

    // The bar over a selection, as over the live view.
    @Composable
    override fun Popups(layout: CodeLayoutInfo) {
        MarkdownBar(LocalCodePanel.current, layout)
        notebook.assist?.completion?.Popup(layout)
    }

    override val linkAt: (Place) -> Pair<Place, Place>? get() = { place ->
        ditto.ide.markdown.MarkdownLinks.rangeAt(editor.buffer.line(place.line), place.column)?.let { Place(place.line, it.first) to Place(place.line, it.last + 1) }
    }
}
