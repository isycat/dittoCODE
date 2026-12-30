package ditto.ide.code.kotlin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import ditto.ide.AnalysisServices
import ditto.ide.code.CodeEditor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import toolkit.files.FilePath

private val analyses by lazy { AnalysisServices.of(KotlinAnalysesCodec, KotlinAnalysesCodec.IMPLEMENTATION) }

/** Kotlin's analysis, where this program has one. */
val kotlinAnalyses: KotlinAnalyses? get() = if (AnalysisServices.available) analyses else null

/**
 * IntelliJ's Kotlin colours for an open file, from [KotlinAnalyses]: after typing pauses for [PAUSE_MILLIS] (IntelliJ's
 * daemon's default delay), the file's text is analysed with its module's other sources, and the marks go over the text
 * only if it has not changed since; until then the marks given last stay in place, moved with the edits. An edit in one
 * open file analyses the others again, as their references may have changed, and so does a new read of a file's build.
 */
object KotlinFollow {
    /** How long typing pauses before an analysis, in milliseconds (IntelliJ's `AUTOREPARSE_DELAY`). */
    const val PAUSE_MILLIS = 300L

    /** Counts the analyses whose marks were given, so what reads the last analysis knows to look again. */
    var analysed by mutableLongStateOf(0)
        private set

    /** Counts the analyses that ended, whether their marks were given or they failed. */
    var ended by mutableLongStateOf(0)
        private set

    /** Counts the kept marks given ahead of an analysis, for measures. */
    var storedGiven by mutableLongStateOf(0)
        private set

    /** Counts edits to any open Kotlin file, so every open one is analysed again after an edit to one. */
    private var edits by mutableLongStateOf(0)

    @OptIn(ExperimentalAtomicApi::class)
    private val documents = AtomicLong(0)

    /** A new document's id for [KotlinAnalyses]: never given twice in a run. */
    @OptIn(ExperimentalAtomicApi::class)
    fun newDocument(): Long = documents.incrementAndFetch()

    private var extensions: Set<String>? = null

    /**
     * Whether [file]'s text is read with its module's Kotlin as it stands in its editor: a `.kt` file, or a Kotlin
     * dialect's declarations ([KotlinAnalyses.declarationExtensions]).
     */
    suspend fun readWithModule(file: FilePath): Boolean {
        val extension = file.name.substringAfterLast('.', "").lowercase()
        if (extension == "kt") return true
        // A dialect comes with a build. Asked of every file that opens, which is not to start the analysis for nothing.
        val analyses = kotlinAnalyses?.takeIf { AnalysisServices.readsBuilds } ?: return false
        val known = extensions ?: analyses.declarationExtensions().toSet().also { extensions = it }
        return extension in known
    }

    // Each new read of a build, asked once for every file that follows them, and only while one does.
    private val builds = flow {
        val analyses = kotlinAnalyses?.takeIf { AnalysisServices.readsBuilds } ?: return@flow
        var revision = 0L
        while (true) {
            revision = analyses.buildRead(revision)
            emit(revision)
        }
    }.shareIn(CoroutineScope(SupervisorJob() + Dispatchers.Default), SharingStarted.WhileSubscribed())

    /** Where a project says which of its Kotlin files was analysed last, in the program's directory in it. */
    internal const val LAST = "cache/kotlin-marks/last"

    /**
     * Makes ready, for the project whose directory [root] has just opened, what its Kotlin is analysed with, where Kotlin
     * of it was analysed before: a project without starts no compiler. [sourceDirectory] is as in [follow].
     */
    suspend fun ready(root: FilePath, sourceDirectory: FilePath?) {
        // The window, its files and what was open come first.
        delay(READY_AFTER_MILLIS)
        if (!ditto.ide.Disk.isFile(root.resolve(".${toolkit.files.Product.id}").resolve(LAST))) return
        runCatching { kotlinAnalyses?.ready(root.text, sourceDirectory?.text) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }
    private const val READY_AFTER_MILLIS = 2_000L

    /** Paints an analysis' [lines] of marks over [editor]'s text; where a theme's grammar colours it, the unused imports alone. */
    internal fun give(editor: CodeEditor, lines: List<IntArray?>) {
        if (editor.colouredByKeys) editor.mark(lines) else editor.markSemantic(unusedImportsOf(lines))
    }

    /**
     * Colours [editor]'s text, document [document] (from [newDocument]), the file [file] among the Kotlin sources under
     * [sourceDirectory], until cancelled. [open] gives the texts of the module's files open in editors. [failed] is
     * told of an analysis that failed, which leaves the colours as they were; [problems] and [hints] of each analysis',
     * and before the first [hints] and usage [counts] of what was kept of the same text.
     */
    suspend fun follow(
        editor: CodeEditor, document: Long, file: FilePath, sourceDirectory: FilePath?, open: suspend () -> List<OpenText>,
        failed: (Throwable) -> Unit, problems: (List<KotlinProblem>) -> Unit = {}, hints: (List<KotlinHint>) -> Unit = {},
        counts: (List<KotlinUsageCount>) -> Unit = {}, onLines: (List<IntArray?>, Long) -> Unit = { _, _ -> },
        forgetOnCancel: () -> Boolean = { true },
    ) {
        val analyses = kotlinAnalyses ?: return
        var seenRevision = editor.revision
        val openedEdits = edits
        // The last analysis' marks given, and the text's revision they are of.
        var givenLines: List<IntArray?>? = null
        var givenRevision = -1L
        try {
            coroutineScope {
                // What was kept of this text's last analysis, shown until the analysis below gives its own.
                launch(start = CoroutineStart.UNDISPATCHED) {
                    val revision = editor.revision
                    val stored = runCatching { analyses.stored(file.text, editor.text) }.getOrNull()
                    if (stored != null && givenLines == null && editor.revision == revision) {
                        givenLines = stored.lines.lines
                        givenRevision = revision
                        give(editor, stored.lines.lines)
                        onLines(stored.lines.lines, revision)
                        hints(stored.hints)
                        stored.counts?.let(counts)
                        storedGiven++
                    }
                }
                // A change of theme alone analyses nothing: the last analysis' marks are given again (an analysis is the same under every theme; only its marks show or not).
                launch {
                    snapshotFlow {
                        // Read for colouredByKeys, which is not state itself: it changes only with the style.
                        editor.styleRevision
                        editor.colouredByKeys to editor.takesSemantic
                    }.collect {
                        val lines = givenLines
                        if (lines != null && givenRevision == editor.revision) give(editor, lines)
                    }
                }
                // Analysed again after an edit, and after a new read of a build where its own differs from what its last
                // analysis was made with (another build's read changes nothing here).
                var buildRead = 0L
                combine(snapshotFlow { editor.revision }, builds.onStart { emit(0L) }) { revision, read -> revision to read }
                    .collectLatest { (revision, read) ->
                        if (read != buildRead) {
                            buildRead = read
                            if (revision == seenRevision && givenRevision == revision && !analyses.buildChanged(document)) return@collectLatest
                        }
                        if (revision != seenRevision) {
                            seenRevision = revision
                            edits++
                        }
                        // After an edit, once typing pauses; a file just opened, at once, as IntelliJ's daemon starts on it.
                        if (edits != openedEdits) delay(PAUSE_MILLIS)
                        val result = runCatching { analyses.colour(document, file.text, editor.text, sourceDirectory?.text, open()) }
                        ended++
                        result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it else failed(it) }
                        val colours = result.getOrNull() ?: return@collectLatest
                        if (editor.revision == revision) {
                            givenLines = colours.lines.lines
                            givenRevision = revision
                            give(editor, colours.lines.lines)
                            onLines(colours.lines.lines, revision)
                            problems(colours.problems)
                            hints(colours.hints)
                            analysed++
                        }
                    }
            }
        } finally {
            if (forgetOnCancel()) withContext(NonCancellable) { runCatching { analyses.forget(document) } }
        }
    }
}
