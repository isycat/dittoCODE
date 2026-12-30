package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import ditto.ide.code.Anchored
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeHint
import ditto.ide.code.CodeMark
import ditto.ide.code.CodeVision
import ditto.ide.code.anchoredHints
import ditto.ide.code.anchoredMarks
import ditto.ide.code.anchoredVisions
import ditto.ide.code.kotlin.KotlinFollow
import ditto.ide.code.kotlin.KotlinUsageCount
import ditto.ide.code.kotlin.OpenText
import ditto.ide.code.kotlin.unusedImport

/**
 * [document]'s Kotlin colours, problems and hints from its analysis ([KotlinFollow]), as document [analysed] there,
 * while the panel shows: its problems and hints go to [marks].
 */
@Composable
internal fun KotlinColoursOf(document: CodeDocument, documents: CodeDocuments, marks: DocumentMarks, analysed: Long) {
    val editor = document.editor
    val shared = document.shared
    val language = editor.language
    // Only the primary view runs the K2 daemon for this file; secondary split views paint its published lines directly.
    if (document.isPrimaryView) {
        // Keyed on the file as well, so a file moved while open is analysed under its new path.
        LaunchedEffect(editor, document.file) {
            var reported: String? = null
            KotlinFollow.follow(editor, analysed, document.file, documents.sourceDirectory, open = documents::openKotlinTexts, problems = { found ->
                // A library's source is read against the library itself, whose own declarations it then repeats: what
                // the compiler says of it there is not about the library.
                if (document.readOnly) return@follow
                val length = editor.buffer.offsetOf(editor.buffer.end)
                marks.problems = anchoredMarks(found.map { CodeMark(editor.buffer.placeOf(it.start.coerceIn(0, length)), editor.buffer.placeOf(it.end.coerceIn(0, length)), it.error, it.message, underlined = it.key != unusedImport, key = it.key) })
                document.hasErrors = found.any { it.error }
            }, hints = { found ->
                if (document.readOnly) return@follow
                val length = editor.buffer.offsetOf(editor.buffer.end)
                marks.hints = anchoredHints(found.map { CodeHint(editor.buffer.placeOf(it.offset.coerceIn(0, length)), it.text) })
            }, counts = { found ->
                if (!document.readOnly) marks.visions = kotlinVisions(editor, found)
            }, onLines = { lines, revision ->
                shared.kotlinLines = lines
                shared.kotlinLinesRevision = revision
            }, forgetOnCancel = {
                shared.views.isEmpty() || document.editor.language !== language
            }, failed = { failure ->
                // Logged once per distinct failure message, not at each pause in typing.
                val said = "${failure::class.simpleName}: ${failure.message}"
                if (said != reported) documents.log.warning("Kotlin colouring of ${document.name} failed ($said); its colours stay as they were")
                reported = said
            })
        }
    } else {
        LaunchedEffect(editor, shared) {
            androidx.compose.runtime.snapshotFlow {
                editor.styleRevision
                Triple(shared.kotlinLines, shared.kotlinLinesRevision, editor.colouredByKeys to editor.takesSemantic)
            }.collect { (lines, revision, _) ->
                if (lines != null && revision == editor.revision) KotlinFollow.give(editor, lines)
            }
        }
    }
}

/** The usages [counted] of [editor]'s text, each above its declaration; [besides] those shown, for the declarations not among them. */
internal fun kotlinVisions(editor: CodeEditor, counted: List<KotlinUsageCount>, besides: Anchored<CodeVision>? = null): Anchored<CodeVision> {
    val length = editor.buffer.offsetOf(editor.buffer.end)
    val visions = counted.map { declaration ->
        CodeVision(
            editor.buffer.placeOf(declaration.start.coerceIn(0, length)), usagesText(declaration.count),
            editor.buffer.placeOf(declaration.name.coerceIn(0, length)),
        )
    }
    val named = visions.mapTo(HashSet()) { it.target }
    return anchoredVisions((visions + besides?.let { shown -> shown.lines().flatMap(shown::startingOn) }.orEmpty().filter { it.target !in named }).sortedBy { it.place })
}

/**
 * The Kotlin files and dialects' files of declarations open in [this] ([KotlinFollow.readWithModule]), each with its
 * text as it stands, unsaved edits included, as the analysis reads them.
 */
internal suspend fun CodeDocuments.openKotlinTexts(): List<OpenText> =
    documents.toList().distinctBy { it.file }.filter { KotlinFollow.readWithModule(it.file) }.map { OpenText(it.file.text, it.editor.text) }
