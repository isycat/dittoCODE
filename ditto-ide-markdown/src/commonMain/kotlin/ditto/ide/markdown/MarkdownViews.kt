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
    override val findsInSource: Boolean get() = true

    @Composable
    override fun Content(modifier: Modifier) {
        val panel = LocalCodePanel.current
        val editor = document.editor
        val notebook = MarkdownModule.notebook(document).takeUnless { document.readOnly }
        MarkdownLive(
            editor, CodeThemes.current, modifier, base = document.file.parent, onLink = { link -> panel.documents.follow(document, link) },
            focusRequester = panel.focus, takeKeys = panel.takeKeys, onKey = { notebook?.key(it) == true || panel.onKey(it) }, onTyped = { notebook?.typed(it) }, spelling = panel.spelling, onContextMenu = panel.contextMenu,
            overlay = { layout -> MarkdownBar(panel, layout) }, cells = notebook, find = panel.find,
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
        MarkdownView(editor.text, CodeThemes.current, modifier, base = document.file.parent, cells = MarkdownModule.notebook(document).takeUnless { document.readOnly }) { link -> panel.documents.follow(document, link) }
    }
}

/** The bar over a Markdown selection, its keys the keys page's. */
@Composable
internal fun MarkdownBar(panel: CodePanel, layout: ditto.ide.code.CodeLayoutInfo) {
    val document = panel.document
    // A match Find has selected is being stepped through, not formatted: the bar would cover what stands by it.
    val editor = document.editor
    val found = editor.found
    if (panel.find?.visible == true && found != null && found.current >= 0 && found.revision == editor.revision &&
        editor.buffer.offsetOf(editor.primary.start) == found.starts[found.current] && editor.buffer.offsetOf(editor.primary.end) == found.ends[found.current]
    ) return
    val keys = panel.documents.host.keys
    MarkdownSelectionBar(document.editor, layout, panel.focus, MarkdownModule.bar(document), { keys?.of(document, MARKDOWN_BAR_KEYS, it) }) { keys?.of(document, MARKDOWN_KEYS, it.id) }
}
