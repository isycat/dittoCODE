package ditto.ide

import androidx.compose.runtime.Composable
import ditto.ide.code.CheckMemory
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place

import androidx.compose.ui.graphics.Color

/** YAML's problems, and an alias's anchor completed after `*` and gone to, as IntelliJ's YAML has them. */
internal class YamlAnalysis(
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val marks: DocumentMarks,
) : WordsAnalysis(yamlAliases(document.editor)) {
    private val editor = document.editor

    @Composable
    override fun Run() {
        RunChecks(document, marks, CheckMemory.YAML) { text ->
            ditto.ide.yaml.YamlChecks.problems(text.toString()).map { TextProblem(it.start, it.end, it.error, it.message) }
        }
        RunCompletion()
    }

    private fun mayBeAlias(place: Place) = ditto.ide.yaml.YamlAnchors.mayBeAt(editor.buffer.line(place.line), place.column)

    private fun anchorAt(place: Place) = if (!mayBeAlias(place)) null else ditto.ide.yaml.YamlAnchors.definitionAt(editor.text, editor.buffer.offsetOf(place))

    override val goToDefinition: (Place) -> Unit get() = { place -> anchorAt(place)?.let { documents.jumpTo(editor, it.start) } }

    override val linkable: suspend (Place) -> Boolean get() = { place -> anchorAt(place) != null }

    // An alias's name underlined whole, its `*` left out.
    override val linkAt: (Place) -> Pair<Place, Place>? get() = { place ->
        if (!mayBeAlias(place)) null
        else ditto.ide.yaml.YamlAnchors.aliasRange(editor.text, editor.buffer.offsetOf(place))?.let { editor.buffer.placeOf(it.first) to editor.buffer.placeOf(it.last + 1) }
    }
}

/** YAML's: after `*`, the anchors before it in its document. */
private fun yamlAliases(editor: CodeEditor): WordCompletion = WordCompletion(
    editor, opens = { it == '*' }, part = ditto.ide.yaml.YamlAnchors::isNamePart,
) { text, offset ->
    ditto.ide.yaml.YamlAnchors.offers(text, offset)?.let { (start, names) -> start to names.map { CompletionItem(it, "a", ANCHOR, "anchor") } }
}

private val ANCHOR = Color(0xFF8AB4FF)
