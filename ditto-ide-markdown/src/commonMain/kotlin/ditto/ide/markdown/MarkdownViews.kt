package ditto.ide.markdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentView
import ditto.ide.CodePanel
import ditto.ide.LocalCodePanel
import ditto.ide.code.CodeThemes
import toolkit.text.loc
import toolkit.ui.Icons

/** Markdown edited as it reads: rendered, its markup showing only where the caret is. */
internal class MarkdownLiveView(private val document: CodeDocument) : CodeDocumentView {
    override val name: String get() = "Live".loc
    override val icon get() = Icons.Font
    override val tip: String get() = "Edit it as it reads: rendered, its markup showing only where the caret is".loc
    override val edits: Boolean get() = true

    @Composable
    override fun Content(modifier: Modifier) {
        val panel = LocalCodePanel.current
        val editor = document.editor
        val cells = notebookOf(document)
        MarkdownLive(
            editor, CodeThemes.current, modifier, base = document.file.parent, onLink = { link -> panel.documents.follow(document, link) },
            focusRequester = panel.focus, takeKeys = panel.takeKeys, onKey = panel.onKey, spelling = panel.spelling, onContextMenu = panel.contextMenu,
            overlay = { layout -> MarkdownBar(panel, layout) }, cells = cells,
        )
    }
}

/** Markdown rendered, as VS Code's preview renders it. */
internal class MarkdownPreviewView(private val document: CodeDocument) : CodeDocumentView {
    override val name: String get() = "Preview".loc
    override val icon get() = Icons.Eye
    override val tip: String get() = "See it rendered, as VS Code's preview renders it".loc

    @Composable
    override fun Content(modifier: Modifier) {
        val panel = LocalCodePanel.current
        val editor = document.editor
        // Read the revision so external changes re-render.
        editor.revision
        val cells = notebookOf(document)
        MarkdownView(editor.text, CodeThemes.current, modifier, base = document.file.parent, cells = cells) { link -> panel.documents.follow(document, link) }
    }
}

/** The bar over a Markdown selection, its keys the keys page's. */
@Composable
internal fun MarkdownBar(panel: CodePanel, layout: ditto.ide.code.CodeLayoutInfo) {
    val document = panel.document
    val keys = panel.documents.host.keys
    MarkdownSelectionBar(document.editor, layout, panel.focus, MarkdownModule.bar(document), { keys?.of(document, MARKDOWN_BAR_KEYS, it) }) { keys?.of(document, MARKDOWN_KEYS, it.id) }
}


/** [document] as a notebook, its runs started from the view that shows it and ended with it. */
@Composable
private fun notebookOf(document: CodeDocument): Notebook {
    val notebook = MarkdownModule.notebook(document)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.DisposableEffect(notebook, scope) {
        notebook.scope = scope
        onDispose { if (notebook.scope === scope) notebook.scope = null }
    }
    return notebook
}
