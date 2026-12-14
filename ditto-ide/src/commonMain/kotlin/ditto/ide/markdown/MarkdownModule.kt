package ditto.ide.markdown

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentData
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import ditto.ide.StructureNode
import ditto.ide.code.CodeFormat
import ditto.ide.code.Language
import toolkit.text.loc
import kotlinx.coroutines.CoroutineScope

/** Markdown: edited live or as written, with its preview; its links followed, formatted as Markdown All in One formats it, outlined by its headings. */
object MarkdownModule : LanguageModule(MarkdownLanguage) {
    override fun formatter(language: Language): CodeFormat.Formatter = MarkdownFormat

    private val BAR = DocumentData { document -> MarkdownBarState { document.altHeld } }

    /** What the selection bar over [document]'s text shows: its keys while Alt is held, and the menu it has open. */
    fun bar(document: CodeDocument): MarkdownBarState = document.data(BAR)

    // Live by default, its source and its preview beside it a click away.
    override fun modes(document: CodeDocument): DocumentModes {
        val live = MarkdownLiveView(document)
        return DocumentModes(listOf(live, MarkdownPreviewView(document)), DocumentMode.View(live), sourceTip = "Edit the Markdown as it is written".loc)
    }

    override val keys: List<toolkit.appshell.keys.KeyDeclaration> get() = ditto.ide.markdown.MarkdownKeys.declarations
    override fun keyActions(document: CodeDocument): List<toolkit.appshell.keys.KeyAction> = ditto.ide.markdown.MarkdownKeys.actions(document)

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis = MarkdownAnalysis(document, documents)
    override val outline: (String) -> List<StructureNode> get() = MarkdownOutline::of
}
