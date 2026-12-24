package ditto.ide.mermaid

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.isycat.compose.ditto.DittoIcons
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import ditto.ide.CodeBlockView
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentView
import ditto.ide.FileMark
import ditto.ide.LanguageModule
import ditto.ide.LocalCodePanel
import ditto.ide.code.CodeTheme
import ditto.ide.code.CodeThemes
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.languages.KeyGrammars
import toolkit.text.loc
import toolkit.ui.Icons

/** Mermaid's diagrams as text: `.mmd` and `.mermaid`, coloured through the grammar VS Code's Mermaid extension brings, commented with `%%`. */
object MermaidLanguage : Language("mermaid", "Mermaid", "mmd", "mermaid") {
    override val lineComment: String get() = "%%"
    override val blockComment: Pair<String, String>? get() = null
    override val folding: IndentFolding = IndentFolding()

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** Mermaid: its files with the diagram beside them as they are typed, and its blocks in Markdown drawn as GitHub draws them. */
object MermaidModule : LanguageModule(MermaidLanguage) {
    override val icon: ImageVector get() = Icons.Eye
    override val mark: FileMark get() = FileMark(DittoIcons.AccountTree, Color(0xFF8BD06A))
    override val grammars: List<String> get() = listOf("mermaid")

    /** How long a file's opening waits at most for the diagrams it shows, so they are there with it. */
    private const val AHEAD_MILLISECONDS = 250

    override fun modes(document: CodeDocument): DocumentModes? =
        if (Diagrams.available) DocumentModes(listOf(DiagramPreview(document)), DocumentMode.Split, sourceTip = "Edit the diagram as it is written".loc) else null

    override fun prepare(document: CodeDocument) {
        val text = document.editor.text
        if (Diagrams.available && text.isNotBlank()) Diagrams.ahead(listOf(text), CodeThemes.current.dark, AHEAD_MILLISECONDS)
    }

    override fun block(language: Language): CodeBlockView? = DiagramBlocks.takeIf { Diagrams.available }

    private object DiagramBlocks : CodeBlockView {
        override fun prepare(codes: List<String>, theme: CodeTheme) = Diagrams.ahead(codes, theme.dark, AHEAD_MILLISECONDS)

        @Composable
        override fun Content(
            code: String, theme: CodeTheme, onEdit: (() -> Unit)?, onLink: (String) -> Unit, modifier: Modifier,
            corner: @Composable (Modifier) -> Unit, source: @Composable () -> Unit,
        ) = DiagramBlock(code, theme, onEdit, onLink, modifier, corner, source)
    }
}

/** The diagram a file is. */
private class DiagramPreview(private val document: CodeDocument) : CodeDocumentView {
    override val name: String get() = "Preview".loc
    override val icon get() = Icons.Eye
    override val tip: String get() = "See the diagram: the wheel zooms it, a drag moves it".loc

    @Composable
    override fun Content(modifier: Modifier) {
        val panel = LocalCodePanel.current
        // Read the revision so every change draws it again.
        document.editor.revision
        DiagramFile(document.editor.text, CodeThemes.current, { link -> panel.documents.follow(document, link) }, modifier)
    }
}
