package ditto.ide.markdown

import androidx.compose.ui.graphics.Color
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentData
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.LanguageSetting
import toolkit.text.SourceText
import toolkit.ui.Icons
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import ditto.ide.FileMark
import ditto.ide.StructureNode
import ditto.ide.code.CodeFormat
import ditto.ide.code.CodeThemes
import ditto.ide.code.Language
import toolkit.text.loc
import kotlinx.coroutines.CoroutineScope

/** Markdown: edited live or as written, with its preview; its links followed, formatted as Markdown All in One formats it, outlined by its headings. */
object MarkdownModule : LanguageModule(MarkdownLanguage) {
    override fun formatter(language: Language): CodeFormat.Formatter = MarkdownFormat
    override val mark: FileMark get() = FileMark(Icons.Text, Color(0xFF9AA0AE))
    override val formatting: SourceText get() = "Its tables laid out as Markdown All in One lays them out"

    /** How a Markdown file shows as it opens: [LIVE], its source, both side by side, or its preview. */
    val OPENS_IN = LanguageSetting.Choice(
        "ide-markdown-opens-in", "Opens in", "How a Markdown file shows as it opens. The switch over it changes it for that file",
        listOf(LIVE, SOURCE, SPLIT, PREVIEW), LIVE, { it }, { mode ->
            when (mode) {
                LIVE -> "Live"
                SOURCE -> "Source"
                SPLIT -> "Split"
                else -> "Preview"
            }
        },
    )

    /** Where a picture put into a Markdown file is kept: in the file itself, or in a file of its own beside it ([PICTURES_APART]). */
    val PICTURES = LanguageSetting.Choice(
        "ide-markdown-pictures", "Pictures", "Where a picture pasted into a Markdown file is kept. GitHub shows only those in separate files",
        listOf(PICTURES_WITHIN, PICTURES_APART), PICTURES_WITHIN, { it }, { if (it == PICTURES_APART) "As separate files" else "In the file" },
    )
    override val settings: List<LanguageSetting<*>> get() = listOf(OPENS_IN, PICTURES)

    private val BAR = DocumentData { document -> MarkdownBarState { document.altHeld } }

    /** What the selection bar over [document]'s text shows: its keys while Alt is held, and the menu it has open. */
    fun bar(document: CodeDocument): MarkdownBarState = document.data(BAR)

    private val NOTEBOOK = DocumentData { document -> Notebook(document.editor) }

    /** [document] as a notebook: what runs its code blocks, which holds nothing until one is run. */
    fun notebook(document: CodeDocument): Notebook = document.data(NOTEBOOK)

    // Once a block of it ran, over the foot of whichever view shows: what its variables hold, and all its blocks at once
    // where it still has any, or the run under way stopped.
    @androidx.compose.runtime.Composable
    override fun Floating(document: CodeDocument) {
        val notebook = notebook(document)
        if (notebook.started) RunBar(notebook, document, ditto.ide.LocalCodePanel.current.documents, done = document::takeKeyboard)
    }

    // Live unless chosen otherwise (OPENS_IN), its source and its preview beside it a click away.
    override fun modes(document: CodeDocument): DocumentModes {
        val live = MarkdownLiveView(document)
        val preview = MarkdownPreviewView(document)
        val initial = when (OPENS_IN.value) {
            SOURCE -> DocumentMode.Source
            SPLIT -> DocumentMode.Split
            PREVIEW -> DocumentMode.View(preview)
            else -> DocumentMode.View(live)
        }
        return DocumentModes(listOf(live, preview), initial, order = listOf(DocumentMode.View(live), DocumentMode.Source, DocumentMode.Split, DocumentMode.View(preview)), sourceTip = "Edit the Markdown as it is written".loc)
    }

    // A diagram's block is there with the text, at its height, not a moment after it; huge files skip joining a flat string.
    override fun prepare(document: CodeDocument) {
        if (document.editor.buffer.length <= LONGEST_AHEAD) readBlocksAhead(document.editor.text, CodeThemes.current)
    }

    override val keys: List<toolkit.appshell.keys.KeyDeclaration> get() = ditto.ide.markdown.MarkdownKeys.declarations
    override fun keyActions(document: CodeDocument): List<toolkit.appshell.keys.KeyAction> = ditto.ide.markdown.MarkdownKeys.actions(document)

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = MarkdownAnalysis(document, documents, marks)
    override val outline: (String) -> List<StructureNode> get() = MarkdownOutline::of

    private const val PICTURES_WITHIN = "in-file"
    internal const val PICTURES_APART = "separate-files"
    private const val LIVE = "live"
    private const val SOURCE = "source"
    private const val SPLIT = "split"
    private const val PREVIEW = "preview"
}
