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
            ditto.ide.yaml.YamlChecks.problems(text).map { TextProblem(it.start, it.end, it.error, it.message) }
        }
        RunCompletion()
    }

    private fun mayBeAlias(place: Place) = ditto.ide.yaml.YamlAnchors.mayBeAt(editor.buffer.line(place.line), place.column)

    // Snapshot backed by packed lines so Ctrl+hover/click over a huge YAML file avoids joining a flat string.
    private var snapshotRevision = -1L
    private var snapshotText: ditto.ide.code.LinesText? = null

    private fun linesText(): ditto.ide.code.LinesText {
        val len = editor.buffer.length
        if (len > 1 shl 18) {
            snapshotText = null
            snapshotRevision = -1L
            return ditto.ide.code.LinesText(editor.buffer.snapshot(), len)
        }
        val rev = editor.revision
        snapshotText?.takeIf { snapshotRevision == rev }?.let { return it }
        return ditto.ide.code.LinesText(editor.buffer.snapshot(), len).also {
            snapshotRevision = rev
            snapshotText = it
        }
    }

    private fun anchorAt(place: Place) = if (!mayBeAlias(place)) null else ditto.ide.yaml.YamlAnchors.definitionAt(linesText(), editor.buffer.offsetOf(place))

    override val goToDefinition: (Place) -> Unit get() = { place -> anchorAt(place)?.let { documents.jumpTo(editor, it.start) } }

    override val linkable: suspend (Place) -> Boolean get() = { place -> anchorAt(place) != null }

    // An alias's name underlined whole, its `*` left out.
    override val linkAt: (Place) -> Pair<Place, Place>? get() = { place ->
        if (!mayBeAlias(place)) null
        else ditto.ide.yaml.YamlAnchors.aliasRange(linesText(), editor.buffer.offsetOf(place))?.let { editor.buffer.placeOf(it.first) to editor.buffer.placeOf(it.last + 1) }
    }
}

/** YAML's: after `*`, the anchors before it in its document (skipped on giant files to keep typing off the UI thread). */
private fun yamlAliases(editor: CodeEditor): WordCompletion = WordCompletion.overLines(
    editor, opens = { it == '*' }, part = ditto.ide.yaml.YamlAnchors::isNamePart,
) { text, offset ->
    if (!CheckMemory.fits(text.length, CheckMemory.YAML)) null
    else ditto.ide.yaml.YamlAnchors.offers(text, offset)?.let { (start, names) -> start to names.map { CompletionItem(it, "a", ANCHOR, "anchor") } }
}

private val ANCHOR = Color(0xFF8AB4FF)
