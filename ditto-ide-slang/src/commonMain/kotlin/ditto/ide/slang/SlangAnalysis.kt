package ditto.ide.slang

import ditto.ide.tell
import com.isycat.compose.ditto.Tone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.CompletionItem
import ditto.ide.DocumentMarks
import ditto.ide.WordCompletion
import ditto.ide.WordsAnalysis
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeMark
import ditto.ide.code.Place
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Slang's problems, as slangd (shipped with dittoCODE) publishes them for the project, as VS Code's Slang extension
 * shows them; and its names and its imported modules', completed and gone to as the shader's own index reads them.
 */
internal class SlangDocumentAnalysis(
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val marks: DocumentMarks,
) : WordsAnalysis(slangCompletion(document.editor, SlangModule.index(documents)::inCommentOrString) { SlangModule.index(documents).visible(document.file, document.editor.text) }) {
    private val editor: CodeEditor = document.editor

    /** The declaration of the Slang name at [place]: in the shader, or in a module it imports. */
    private fun definition(place: Place): SlangSymbol? {
        val text = editor.text
        return SlangCompletions.definition(text, editor.buffer.offsetOf(place), SlangModule.index(documents).visible(document.file, text))
    }

    /** Goes to where the Slang name at a place is declared: here, or in the module that declares it. */
    override val goToDefinition: (Place) -> Unit get() = goTo@{ place ->
        val found = definition(place) ?: return@goTo
        val from = documents.navigation.here()
        val target = found.file?.let { if (it == document.file) document else documents.openFile(it) ?: return@goTo } ?: document
        target.editor.selectOne(target.editor.buffer.placeOf(found.at.coerceIn(0, target.editor.buffer.length)))
        target.editor.reveal(centre = true)
        documents.navigation.jumped(from)
    }

    override val linkable: suspend (Place) -> Boolean get() = { place -> definition(place) != null }

    @Composable
    override fun Run() {
        RunCompletion()
        LaunchedEffect(editor, document.file) {
            val file = document.file
            var said: String? = null
            // A server that stops is started again, and the shader opened on it again, with its text as it is then.
            while (true) {
                val server = Slangd.start(documents.host.root) ?: return@LaunchedEffect
                if (server.started()) {
                    server.opened(file, editor.text)
                    val listening = editor.buffer.listen { change -> server.changed(file, change) }
                    try {
                        coroutineScope {
                            val showing = launch {
                                server.problems(file).collect { found ->
                                    val buffer = editor.buffer
                                    marks.problems = ditto.ide.code.anchoredMarks(found.map { CodeMark(buffer.clamp(it.start), buffer.clamp(it.end), it.error, it.message) })
                                    document.hasErrors = found.any { it.error }
                                }
                            }
                            server.ended()
                            showing.cancel()
                        }
                    } finally {
                        listening.close()
                        server.closed(file)
                        marks.problems = ditto.ide.code.Anchored.none()
                        document.hasErrors = false
                    }
                }
                val why = server.ended()
                if (why != said) documents.tell("Slang checks of ${document.name} are off: $why", Tone.Failed, document)
                said = why
                delay(Slangd.RETRY_MILLIS)
            }
        }
    }
}

/**
 * Slang's completion: its names, its modules', and after a dot the members of what is before it; none in a
 * comment or a string ([quiet]).
 */
private fun slangCompletion(editor: CodeEditor, quiet: (String, Int) -> Boolean, symbols: () -> List<SlangSymbol>): WordCompletion = WordCompletion(
    editor, opens = { SlangSyntax.isIdentifierStart(it) || it == '.' }, part = SlangSyntax::isIdentifierPart,
) { text, offset ->
    // Already ordered and matched by what was typed, as Slang's own completion has them.
    if (quiet(text, offset)) null
    else SlangCompletions.typed(text, offset).first to SlangCompletions.at(text, offset, symbols()).map { CompletionItem(it.text, mark(it.kind), tint(it.kind), it.detail) }
}

private fun mark(kind: SlangSymbolKind?): String = when (kind) {
    SlangSymbolKind.TYPE -> "t"
    SlangSymbolKind.FUNCTION -> "f"
    SlangSymbolKind.FIELD -> "p"
    SlangSymbolKind.VARIABLE -> "v"
    SlangSymbolKind.CONSTANT -> "c"
    null -> "k"
}

private fun tint(kind: SlangSymbolKind?): Color = when (kind) {
    SlangSymbolKind.TYPE -> Color(0xFF6FD0C5)
    SlangSymbolKind.FUNCTION -> Color(0xFFE5B567)
    SlangSymbolKind.FIELD, SlangSymbolKind.VARIABLE -> Color(0xFF8AB4FF)
    SlangSymbolKind.CONSTANT -> Color(0xFFC792EA)
    null -> Color(0xFFA3A7B3)
}
