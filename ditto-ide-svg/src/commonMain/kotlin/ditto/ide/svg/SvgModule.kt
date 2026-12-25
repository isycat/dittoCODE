package ditto.ide.svg

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentView
import ditto.ide.FileMark
import ditto.ide.LanguageModule
import ditto.ide.code.CodeThemes
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.languages.KeyGrammars
import ditto.ide.library.ParserLibrary
import toolkit.text.loc
import toolkit.ui.Icons

/**
 * SVG as text: `.svg`, coloured through the XML grammar as VS Code colours it, commented with `<!-- -->`, indented after
 * an opening tag, folded by indentation and by `<!-- #region -->` markers.
 */
object SvgLanguage : Language("svg", "SVG", "svg") {
    override val lineComment: String? get() = null
    override val blockComment: Pair<String, String> get() = "<!--" to "-->"
    override val brackets: String get() = "()[]{}"
    override val surrounds: String get() = ""
    override val folding: IndentFolding = IndentFolding(markers = Regex("^\\s*<!--\\s*#region\\b.*-->") to Regex("^\\s*<!--\\s*#endregion\\b.*-->"))

    // An element left open on the line (not closed on it, nor closing itself), or a comment or a `{` of its styles left open.
    private val INDENTS = Regex("<(?![?!/])([-_.:A-Za-z0-9]+)(?=\\s|>|$)(?:[^>\"']|\"[^\"]*\"|'[^']*')*(?<!/)>(?!.*</\\1\\s*>)|<!--(?!.*-->)|\\{[^}\"']*$")

    override fun indentsAfter(before: String): Boolean = INDENTS.containsMatchIn(before)

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** SVG: its source, and the picture it is beside it as it is typed. */
object SvgModule : LanguageModule(SvgLanguage) {
    override val icon: ImageVector get() = Icons.Texture
    override val mark: FileMark get() = FileMark.Picture
    override val grammars: List<String> get() = listOf("svg")

    override fun modes(document: CodeDocument): DocumentModes? =
        if (ParserLibrary.available) DocumentModes(listOf(SvgPreview(document)), DocumentMode.Split, sourceTip = "Edit the image as it is written".loc) else null
}

/** The picture a file is. */
private class SvgPreview(private val document: CodeDocument) : CodeDocumentView {
    override val name: String get() = "Preview".loc
    override val icon get() = Icons.Eye
    override val tip: String get() = "See the image".loc

    @Composable
    override fun Content(modifier: Modifier) {
        // Read the revision so every change draws it again.
        document.editor.revision
        SvgFile(document.editor.text, document.file.parent, document.file.name, CodeThemes.current, modifier)
    }
}
