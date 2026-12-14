package ditto.ide.markdown

import androidx.compose.runtime.Composable
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.LocalCodePanel
import ditto.ide.PlainAnalysis
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.Place

/** Markdown: its links followed with Ctrl+click and underlined whole under Ctrl, the bar over a selection. */
internal class MarkdownAnalysis(private val document: CodeDocument, private val documents: CodeDocuments) : PlainAnalysis() {
    private val editor = document.editor

    @Composable
    override fun Run() {}

    override val followLink: (Place) -> Unit get() = { place ->
        ditto.ide.markdown.MarkdownLinks.destinationAt(editor.buffer.line(place.line), place.column)?.let { documents.follow(document, it) }
    }

    // The bar over a selection, as over the live view.
    @Composable
    override fun Popups(layout: CodeLayoutInfo) = MarkdownBar(LocalCodePanel.current, layout)

    override val linkAt: (Place) -> Pair<Place, Place>? get() = { place ->
        ditto.ide.markdown.MarkdownLinks.rangeAt(editor.buffer.line(place.line), place.column)?.let { Place(place.line, it.first) to Place(place.line, it.last + 1) }
    }
}
