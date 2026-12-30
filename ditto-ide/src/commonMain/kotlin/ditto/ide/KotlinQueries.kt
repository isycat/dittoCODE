package ditto.ide

import com.isycat.compose.ditto.Tone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeStripe
import ditto.ide.code.CodeThemes
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinAnalyses
import ditto.ide.code.kotlin.KotlinFollow
import ditto.ide.code.kotlin.KotlinOccurrenceMarks
import ditto.ide.code.kotlin.KotlinUses
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import toolkit.files.FilePath
import toolkit.text.loc

/**
 * What a Kotlin document asks of its analysis beside its colours, in both programs: the uses of the name at the caret,
 * the usage counts above its declarations, Parameter Info, go to definition and implementation, Find Usages and hover.
 * [analysed] is the document's id in [analyses], which keeps its last analysis under it.
 */
internal class KotlinQueries(
    private val analyses: KotlinAnalyses,
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val scope: CoroutineScope,
    private val marks: DocumentMarks,
    private val analysed: Long,
) {
    private val editor: CodeEditor = document.editor
    private val file: String get() = document.file.text
    private val sources: String? get() = documents.sourceDirectory?.text

    val parameters = ParameterInfoState(editor, scope) { place ->
        analyses.parameterInfo(file, editor.text, editor.buffer.offsetOf(place), sources, documents.openKotlinTexts())
    }

    /** Where the text is drawn, once it shows. */
    var layout: CodeLayoutInfo? = null

    /** What of the text shows, by its offsets: from the first line's start to the last one's end. */
    private fun shown(): IntRange? {
        val layout = layout?.takeIf { it.visibleHeight > 0f && it.visibleHeight < Float.MAX_VALUE } ?: return null
        val last = layout.placeAt(Offset(0f, layout.visibleHeight)).line
        return editor.buffer.offsetOf(Place(layout.placeAt(Offset.Zero).line, 0))..editor.buffer.offsetOf(editor.buffer.clamp(Place(last + 1, 0)))
    }

    /** Follows the text, the caret and the analysis; [listing] is whether a refactoring's list stands for the marks now. */
    @Composable
    fun Run(listing: () -> Boolean) {
        // The usages of the file's declarations across the module, counted once the text and its colours have settled,
        // as IntelliJ's code vision counts them: giving way to colouring, the counts given last kept in place meanwhile.
        // Those in sight first, as the rest of a large file's can take many times as long; and of them, those few files
        // name, as `text` or `start` can take many times as long as all others.
        if (!document.readOnly && document.isPrimaryView) LaunchedEffect(editor, document.file) {
            var countedRevision = -1L
            snapshotFlow { editor.revision to KotlinFollow.analysed }.collectLatest { (revision, analysed) ->
                if (analysed == 0L) return@collectLatest
                if (countedRevision >= 0L) delay(KotlinFollow.PAUSE_MILLIS)
                val text = editor.text
                val shown = shown()
                for ((within, quick) in listOfNotNull(shown?.let { it to true }, shown?.let { it to false }, null to false)) {
                    val counted = try {
                        analyses.usageCounts(file, text, sources, documents.openKotlinTexts(), within, quick)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        documents.log.warning("Counting the usages in ${document.name} failed (${failure::class.simpleName}: ${failure.message})")
                        null
                    } ?: return@collectLatest
                    if (editor.revision != revision) return@collectLatest
                    marks.visions = kotlinVisions(editor, counted, besides = marks.visions.takeIf { within != null })
                }
                countedRevision = revision
            }
        }
        // The uses of the name at the caret, read and written, from the last analysis of the text as it is, with a tick
        // for each on the scrollbar.
        LaunchedEffect(editor) {
            snapshotFlow { Triple(editor.primary, editor.revision, KotlinFollow.analysed) to (CodeThemes.current to editor.colouredByKeys) to listing() }.collectLatest { (state, listed) ->
                val (at, theme) = state
                val (primary, revision, _) = at
                // A list of what to introduce marks what its item stands for there meanwhile; its closing marks the uses again.
                if (listed) return@collectLatest
                if (!theme.second || !primary.empty) {
                    editor.markOver(emptyMap())
                    marks.stripes = emptyList()
                    return@collectLatest
                }
                val text = editor.text
                val found = try {
                    analyses.occurrences(analysed, text, editor.buffer.offsetOf(primary.caret))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    null
                }.orEmpty()
                if (editor.revision != revision || listing()) return@collectLatest
                editor.markOver(KotlinOccurrenceMarks.byLine(found, editor.buffer::placeOf))
                marks.stripes = found.map { use -> editor.buffer.placeOf(use.start).let { CodeStripe(it.line, KotlinOccurrenceMarks.keyOf(use), it.column) } }
            }
        }
        LaunchedEffect(parameters) { parameters.follow() }
    }

    /** Goes to where the Kotlin name at [place] was declared: here, or in the module's file that declares it. */
    val goToDefinition: (Place) -> Unit = { place ->
        val from = documents.navigation.here()
        val text = editor.text
        val offset = editor.buffer.offsetOf(place)
        val revision = editor.revision
        scope.launch {
            val found = runCatching { analyses.definition(analysed, file, text, offset, sources, documents.openKotlinTexts()) }.getOrNull() ?: return@launch
            // Text typed meanwhile moved what was found: the place is no longer known.
            if (editor.revision != revision) return@launch
            val foundFile = FilePath.of(found.file)
            val target = if (foundFile == document.file) document else documents.openFile(foundFile) ?: return@launch
            val at = target.editor.buffer.placeOf(found.offset.coerceIn(0, target.editor.buffer.offsetOf(target.editor.buffer.end)))
            target.editor.selectOne(at)
            target.editor.reveal(centre = true)
            documents.navigation.jumped(from)
        }
    }

    /**
     * Lists the uses of the Kotlin name at a place across the module (Find Usages); a hint says where there are none.
     * Exact: of the declaration alone, as its usages are counted, not with its overrides.
     */
    val findUsages: (Place, Boolean) -> Unit = { place, exact ->
        val text = editor.text
        val offset = editor.buffer.offsetOf(place)
        val revision = editor.revision
        scope.launch {
            val uses = try {
                analyses.uses(file, text, offset, sources, documents.openKotlinTexts(), exact, conventions = true)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                documents.tellFailed("Finding the usages".loc, document, failure)
                return@launch
            }
            // Text typed meanwhile moved what was found.
            if (editor.revision != revision) return@launch
            if (uses == null || !documents.usages.show(uses.listed())) {
                documents.tellAt(editor, if (uses == null) "Nothing here to find the usages of".loc else "No usages of {name} found in the project".loc("name" to uses.name), Tone.Quiet)
            }
        }
    }

    /** Lists the implementations of the Kotlin class, interface or member at a place across the module, or goes to the one there is. */
    val goToImplementation: (Place) -> Unit = { place ->
        val text = editor.text
        val offset = editor.buffer.offsetOf(place)
        val revision = editor.revision
        scope.launch {
            val found = try {
                analyses.implementations(file, text, offset, sources, documents.openKotlinTexts())
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                documents.tellFailed("Finding the implementations".loc, document, failure)
                return@launch
            }
            if (editor.revision != revision) return@launch
            if (found == null || !documents.usages.showImplementations(found.listed())) documents.tellAt(editor, "No implementations found".loc, Tone.Quiet)
        }
    }

    val linkable: suspend (Place) -> Boolean = { place -> analyses.hasDefinition(analysed, file, editor.text, editor.buffer.offsetOf(place)) }

    val inspect: suspend (Selection, Boolean) -> Inspection? = { at, asked ->
        analyses.inspect(analysed, file, editor.text, editor.buffer.offsetOf(at.start), editor.buffer.offsetOf(at.end), asked, sources, documents.openKotlinTexts())
    }
}

/** The uses as Find Usages lists them. */
internal fun KotlinUses.listed(): Usages = Usages(
    name,
    byFile.mapKeys { FilePath.of(it.key) },
    declared.mapKeys { FilePath.of(it.key) },
    texts.mapKeys { FilePath.of(it.key) },
)
