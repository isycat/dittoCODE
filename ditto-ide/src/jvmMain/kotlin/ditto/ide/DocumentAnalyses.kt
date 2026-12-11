package ditto.ide

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeMark
import ditto.ide.code.CodeThemes
import ditto.ide.code.Place
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.RustLanguage
import ditto.ide.code.languages.SlangLanguage
import ditto.ide.code.rust.RustAnalyzer
import ditto.ide.code.slang.Slangd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.Label
import toolkit.ui.Theme
import toolkit.files.FilePath
import toolkit.ui.spell.learnProject
import toolkit.files.filePath
import toolkit.files.path

internal actual object LanguageServices {
    /**
     * Kotlin's analysis by the Kotlin compiler, Rust's by rust-analyzer, Slang's problems by slangd, each running beside
     * the program.
     */
    actual fun analysisOf(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
        when (document.editor.language) {
            KotlinLanguage -> KotlinDocumentAnalysis(document, documents, scope, marks)
            RustLanguage -> RustDocumentAnalysis(document, documents, scope, marks)
            SlangLanguage -> SlangDocumentAnalysis(document, documents, marks)
            else -> null
        }

    actual fun isLibrarySource(file: FilePath): Boolean = ditto.ide.code.kotlin.LibrarySources.isLibrarySource(file.path)

    actual fun editorConfigSaved(file: FilePath) {
        ditto.ide.code.kotlin.KotlinFormat.reloadEditorConfig(file.path)
    }

    actual fun dialectName(fileName: String): String? = ditto.ide.code.kotlin.KotlinDialects.of(fileName)?.displayName

    actual fun symbolsOf(root: FilePath): SymbolSource? = ProjectSymbols.of(root)

    actual fun settingsReloaded() = IntroduceVariableChoices.reload()

    actual fun learnProjectWords(root: FilePath) {
        toolkit.ui.spell.SpellChecking.learnProject(root.path, runCatching { KotlinColouring.classpath() }.getOrDefault(emptyList()))
    }
}

internal actual fun openOutside(link: String): Boolean = runCatching { toolkit.shell.Outside.browse(java.net.URI(link)) }.getOrDefault(false)

internal actual suspend fun <T> interruptible(block: () -> T): T = kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) { block() }

/** The Kotlin files and dialects' files of declarations open in [this], each with its text as it stands, unsaved edits included. */
internal fun CodeDocuments.openKotlin(): Map<java.nio.file.Path, String> =
    documents.filter { KotlinColouring.colours(it.file.path) }.associate { it.file.path to it.editor.text }

/** Where the Kotlin the files of [this] hold is compiled from, as the Kotlin analysis reads it. */
internal val CodeDocuments.kotlinSources: java.nio.file.Path? get() = sourceDirectory?.path

/**
 * Kotlin, as the Kotlin compiler's K2 frontend analyses it ([KotlinColouring]): semantic colours, the compiler's problems
 * and the parameters' names, usage counts, the uses of the name at the caret, completion, actions, Rename, Introduce
 * Variable, Extract Function and Inline, go to definition, Find Usages and hover.
 */
private class KotlinDocumentAnalysis(
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val scope: CoroutineScope,
    private val marks: DocumentMarks,
) : DocumentAnalysis {
    private val editor: CodeEditor = document.editor
    private val completion = KotlinCompletion(editor, document, documents, scope)
    private val parameters = ParameterInfoState(editor, scope) { place ->
        KotlinColouring.parameterInfo(document.file.path, editor.text, editor.buffer.offsetOf(place), documents.kotlinSources, documents.openKotlin())
    }
    private val renaming = InPlaceRename(editor, document, documents, scope, KotlinRename(editor, document, documents, scope))
    private val introduce = KotlinIntroduceVariableUi(editor, document, documents, scope)
    private val extract = KotlinExtractFunctionUi(editor, document, documents, scope)
    private val inlining = KotlinInlineUi(editor, document, documents, scope)
    private val intentions = IntentionsUi(editor, document, documents, scope, KotlinIntentionSource(editor, document, documents)) {
        completion.open != null || renaming.renaming != null || introduce.active || extract.active || inlining.active
    }

    init {
        introduce.busy = { completion.open != null || renaming.renaming != null || intentions.open != null || extract.active || inlining.active }
        extract.busy = { completion.open != null || renaming.renaming != null || intentions.open != null || introduce.active || inlining.active }
        inlining.busy = { completion.open != null || renaming.renaming != null || intentions.open != null || introduce.active || extract.active }
    }

    @Composable
    override fun Run() {
        // Keyed on the file as well, so a file moved while open is analysed under its new path.
        LaunchedEffect(editor, document.file) {
            var reported: String? = null
            KotlinColouring.follow(editor, document.file.path, documents.kotlinSources, open = documents::openKotlin, problems = { found ->
                // A library's source is read against the library itself, whose own declarations it then repeats: what
                // the compiler says of it there is not about the library.
                if (document.readOnly) return@follow
                val length = editor.buffer.offsetOf(editor.buffer.end)
                marks.problems = ditto.ide.code.anchoredMarks(found.map { CodeMark(editor.buffer.placeOf(it.start.coerceIn(0, length)), editor.buffer.placeOf(it.end.coerceIn(0, length)), it.error, it.message, key = it.key) })
                document.hasErrors = found.any { it.error }
            }, hints = { found ->
                if (document.readOnly) return@follow
                val length = editor.buffer.offsetOf(editor.buffer.end)
                marks.hints = ditto.ide.code.anchoredHints(found.map { ditto.ide.code.CodeHint(editor.buffer.placeOf(it.offset.coerceIn(0, length)), it.text) })
            }, failed = { failure ->
                // Logged once per distinct failure message, not at each pause in typing.
                val said = "${failure::class.simpleName}: ${failure.message}"
                if (said != reported) documents.log.warning("Kotlin colouring of ${document.name} failed ($said); its colours stay as they were")
                reported = said
            })
        }
        // The usages of the file's declarations across the module, counted once the text and its colours have settled
        // ([KotlinColouring.usageCounts]), as IntelliJ's code vision counts them: off the interface's thread, giving way
        // to colouring, the counts given last kept in place meanwhile.
        if (!document.readOnly) LaunchedEffect(editor, document.file) {
            snapshotFlow { editor.revision to KotlinColouring.analysed }.collectLatest { (revision, _) ->
                delay(KotlinColouring.PAUSE_MILLIS)
                val text = editor.text
                val counted = try {
                    KotlinColouring.usageCounts(document.file.path, text, documents.kotlinSources, documents.openKotlin())
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    documents.log.warning("Counting the usages in ${document.name} failed (${failure::class.simpleName}: ${failure.message})")
                    null
                } ?: return@collectLatest
                if (editor.revision != revision) return@collectLatest
                val length = editor.buffer.offsetOf(editor.buffer.end)
                marks.visions = ditto.ide.code.anchoredVisions(counted.map { declaration ->
                    ditto.ide.code.CodeVision(
                        editor.buffer.placeOf(declaration.start.coerceIn(0, length)), usagesText(declaration.count),
                        editor.buffer.placeOf(declaration.name.coerceIn(0, length)),
                    )
                })
            }
        }
        LaunchedEffect(completion) { completion.follow() }
        LaunchedEffect(introduce) { introduce.follow() }
        // The tab going ends it: the name kept as it stands, the carets no longer followed.
        DisposableEffect(introduce) { onDispose { introduce.finish() } }
        LaunchedEffect(extract) { extract.follow() }
        DisposableEffect(extract) { onDispose { extract.finish() } }
        LaunchedEffect(inlining) { inlining.follow() }
        DisposableEffect(inlining) { onDispose { inlining.finish() } }
        // The uses of the name at the caret, read and written, from the last analysis of the text as it is, with a tick
        // for each on the scrollbar.
        LaunchedEffect(editor) {
            snapshotFlow { Triple(editor.primary, editor.revision, KotlinColouring.analysed) to (CodeThemes.current to editor.colouredByKeys) to listing() }.collectLatest { (state, listing) ->
                val (at, theme) = state
                val (primary, revision, _) = at
                // A list of what to introduce marks what its item stands for there meanwhile; its closing marks the uses again.
                if (listing) return@collectLatest
                if (!theme.second || !primary.empty) {
                    editor.markOver(emptyMap())
                    marks.stripes = emptyList()
                    return@collectLatest
                }
                val text = editor.text
                val found = try {
                    KotlinColouring.occurrences(editor, text, editor.buffer.offsetOf(primary.caret))
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    null
                }.orEmpty()
                if (editor.revision != revision || listing()) return@collectLatest
                editor.markOver(ditto.ide.code.kotlin.KotlinOccurrences.byLine(found, editor.buffer::placeOf))
                marks.stripes = found.map { use -> ditto.ide.code.CodeStripe(editor.buffer.placeOf(use.start).line, ditto.ide.code.kotlin.KotlinOccurrences.keyOf(use)) }
            }
        }
        LaunchedEffect(intentions) { intentions.follow() }
        LaunchedEffect(renaming) { renaming.follow() }
        LaunchedEffect(parameters) { parameters.follow() }
    }

    // Whether a refactoring's list is open.
    private fun listing() = introduce.choice != null || extract.choice != null || inlining.choice != null

    override fun key(event: KeyEvent): Boolean =
        introduce.key(event) || extract.key(event) || inlining.key(event) || intentions.key(event) || completion.key(event) || renaming.key(event) || parameters.key(event)

    override fun typed(text: String) {
        intentions.close()
        completion.typed(text)
        parameters.typed(text)
    }

    override fun closeCompletion() = completion.close()

    @Composable
    override fun Popups(layout: CodeLayoutInfo) {
        completion.Popup(layout)
        parameters.Popup(layout)
        intentions.Popup(layout)
        introduce.Popup(layout)
        extract.Popup(layout)
        inlining.Popup(layout)
    }

    @Composable
    override fun Status() {
        renaming.Status()
        introduce.naming?.let { naming ->
            Spacer(Modifier.width(10.dp))
            Label(
                if (naming.parts > 1) "Name each part: Tab goes to the next, Shift+Tab back; Enter past the last or Esc keeps them".loc
                else "Name the variable: typed at every use; ↑↓ a name suggested, Enter or Esc keeps it".loc,
                style = Theme.type.small, color = Theme.colors.textSecondary,
            )
        }
        if (extract.naming != null) {
            Spacer(Modifier.width(10.dp))
            Label("Name the function: typed in its declaration and its call; ↑↓ a name suggested, Enter or Esc keeps it".loc, style = Theme.type.small, color = Theme.colors.textSecondary)
        }
    }

    /** Goes to where the Kotlin name at [place] was declared: here, or in the module's file that declares it. */
    override val goToDefinition: (Place) -> Unit = { place ->
        val from = documents.navigation.here()
        val text = editor.text
        val offset = editor.buffer.offsetOf(place)
        val revision = editor.revision
        scope.launch {
            val found = runCatching { KotlinColouring.definition(editor, document.file.path, text, offset, documents.kotlinSources, documents.openKotlin()) }.getOrNull() ?: return@launch
            // Text typed meanwhile moved what was found: the place is no longer known.
            if (editor.revision != revision) return@launch
            val target = if (found.file == document.file.path) document else documents.openFile(found.file.filePath) ?: return@launch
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
    override val findUsages: (Place, Boolean) -> Unit = { place, exact ->
        val text = editor.text
        val offset = editor.buffer.offsetOf(place)
        val revision = editor.revision
        scope.launch {
            val open = documents.openKotlin()
            val uses = try {
                KotlinColouring.uses(document.file.path, text, offset, documents.kotlinSources, open, exact, conventions = true)
            } catch (failure: kotlinx.coroutines.CancellationException) {
                throw failure
            } catch (failure: Exception) {
                documents.log.error("Finding the usages in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                return@launch
            }
            // Text typed meanwhile moved what was found.
            if (editor.revision != revision) return@launch
            if (uses == null || !documents.usages.show(uses.listed())) {
                editor.hint = if (uses == null) "Nothing here to find the usages of" else "No usages of ${uses.name} found in the project"
            }
        }
    }

    /** Lists the implementations of the Kotlin class, interface or member at a place across the module, or goes to the one there is. */
    override val parameterInfo: () -> Unit = { parameters.show() }
    override val parameterInfoShown: ParameterInfo? get() = parameters.shown?.info

    override val structure: suspend () -> List<StructureNode> = {
        val text = editor.text
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ditto.ide.code.kotlin.KotlinStructure.of(document.file.name, text) }
    }

    override val goToImplementation: (Place) -> Unit = { place ->
        val text = editor.text
        val offset = editor.buffer.offsetOf(place)
        val revision = editor.revision
        scope.launch {
            val found = try {
                KotlinColouring.implementations(document.file.path, text, offset, documents.kotlinSources, documents.openKotlin())
            } catch (failure: kotlinx.coroutines.CancellationException) {
                throw failure
            } catch (failure: Exception) {
                documents.log.error("Finding the implementations in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                return@launch
            }
            if (editor.revision != revision) return@launch
            if (found == null || !documents.usages.showImplementations(found.listed())) editor.hint = "No implementations found"
        }
    }

    override val linkable: suspend (Place) -> Boolean = { place -> KotlinColouring.hasDefinition(editor, document.file.path, editor.text, editor.buffer.offsetOf(place)) }

    override val documentation: suspend (Place) -> String? = { place -> KotlinColouring.documentation(editor, editor.text, editor.buffer.offsetOf(place)) }

    override val rename: () -> Unit = {
        introduce.finish()
        extract.finish()
        inlining.finish()
        renaming.start()
    }

    override val introduceVariable: () -> Unit = { introduce.start() }
    override val extractFunction: () -> Unit = { extract.start() }
    override val inline: () -> Unit = { inlining.start() }
    override val complete: () -> Unit = { completion.offer(asked = true) }
    override val showIntentions: () -> Unit = { intentions.show() }
    override val intentionsUsable: Boolean get() = intentions.usable
    override val offered: List<String>? get() = completion.open?.offers?.map { it.text }
    override val intentionsOffered: List<String>? get() = intentions.open?.actions?.map { it.text }
    override val bulb get() = intentions.bulb

    override fun onBulb() {
        intentions.show()
    }

    override fun onBlur() = intentions.close()
}

/** How long the text rests before the counts of uses above its declarations are asked for again, in milliseconds. */
private const val COUNT_PAUSE_MILLIS = 400L

/** How long the caret rests before the uses of the name under it are asked for, in milliseconds. */
private const val USES_PAUSE_MILLIS = 40L

/** How long the text rests before the names before its arguments are asked for again, in milliseconds. */
private const val HINT_PAUSE_MILLIS = 150L

// How rust-analyzer's semantic tokens are laid on: as semantic classes a VS Code theme styles, or as a JetBrains scheme's keys.
private const val SEMANTIC = 0
private const val KEYS = 1

/** Rust, as rust-analyzer analyses it: its problems as it publishes them, completion, hover, go to definition, Find Usages and Rename. */
private class RustDocumentAnalysis(
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val scope: CoroutineScope,
    private val marks: DocumentMarks,
) : DocumentAnalysis {
    private val editor: CodeEditor = document.editor
    private val completion = RustCompletion(editor, document, scope)
    private val parameters = ParameterInfoState(editor, scope) { place -> RustAnalyzer.running(document.file.path)?.parameterInfo(document.file.path, place) }
    private val renaming = InPlaceRename(editor, document, documents, scope, RustRename(editor, document, documents, scope))
    // Counts the times rust-analyzer's reading of the file changed (its problems came): what the actions and the uses at the caret follow.
    private var readings by androidx.compose.runtime.mutableIntStateOf(0)
    private val expansion = MacroExpansionState(editor, scope) { place ->
        RustAnalyzer.running(document.file.path)?.expandMacro(document.file.path, place)?.let { (name, code) -> MacroExpansion(name, code) }
    }
    private val intentionSource = RustIntentionSource(editor, document, documents, expand = { expansion.show(it) }) { readings }
    private val intentions = IntentionsUi(editor, document, documents, scope, intentionSource) { completion.open != null || renaming.renaming != null }
    private val refactoring = RustRefactoring(editor, document, scope, intentionSource) { renaming.start() }

    @Composable
    override fun Run() {
        LaunchedEffect(completion) { completion.follow() }
        LaunchedEffect(renaming) { renaming.follow() }
        LaunchedEffect(expansion) { expansion.follow() }
        LaunchedEffect(parameters) { parameters.follow() }
        LaunchedEffect(intentions) { intentions.follow() }
        // The uses of the name at the caret, read and written, with a tick for each on the scrollbar, as Kotlin's are.
        LaunchedEffect(editor, document.file) {
            val file = document.file.path
            snapshotFlow { Triple(editor.primary, editor.revision, readings) to (CodeThemes.current to editor.colouredByKeys) }.collectLatest { (state, theme) ->
                val (primary, revision, _) = state
                if (!primary.empty) {
                    editor.markOver(emptyMap())
                    editor.uses = null
                    marks.stripes = emptyList()
                    return@collectLatest
                }
                // Rested on in real time (keys held down move the caret fast), whatever clock the interface's own coroutines keep.
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(USES_PAUSE_MILLIS) }
                val server = RustAnalyzer.running(file) ?: return@collectLatest
                // No answer is none: marks of the name the caret left must not stay.
                val found = server.uses(file, primary.caret).orEmpty()
                if (editor.revision != revision) return@collectLatest
                val buffer = editor.buffer
                val uses = found.map { ditto.ide.code.kotlin.KotlinOccurrences.Occurrence(buffer.offsetOf(buffer.clamp(it.start)), buffer.offsetOf(buffer.clamp(it.end)), it.write) }.sortedBy { it.start }
                // Marked by a theme's keys where it colours by them; painted in its word highlight where a grammar colours the text.
                if (theme.second) {
                    editor.uses = null
                    editor.markOver(ditto.ide.code.kotlin.KotlinOccurrences.byLine(uses, buffer::placeOf))
                } else {
                    editor.markOver(emptyMap())
                    editor.uses = ditto.ide.code.FoundMatches(uses.map { it.start }.toIntArray(), uses.map { it.end }.toIntArray(), -1, revision)
                }
                marks.stripes = uses.map { use -> ditto.ide.code.CodeStripe(buffer.placeOf(use.start).line, ditto.ide.code.kotlin.KotlinOccurrences.keyOf(use)) }
            }
        }
        LaunchedEffect(editor, document.file) {
            val file = document.file.path
            var said: String? = null
            // A server that stops is started again, and the document opened on it again, with its text as it is then.
            while (true) {
                val server = RustAnalyzer.start(file) ?: return@LaunchedEffect
                if (server.started()) {
                    // Opened with the text as it is now, then told each change from here on, on this thread, so none is missed.
                    server.opened(file, editor.text)
                    val listening = editor.buffer.listen { change -> server.changed(file, change) }
                    try {
                        coroutineScope {
                            // Saved, rust-analyzer runs `cargo check` over the workspace, as VS Code's does.
                            val saving = launch { snapshotFlow { document.saved }.drop(1).collect { server.saved(file) } }
                            val showing = launch {
                                server.problems(file).collect { found ->
                                    val buffer = editor.buffer
                                    marks.problems = ditto.ide.code.anchoredMarks(found.map { CodeMark(buffer.clamp(it.start), buffer.clamp(it.end), it.error, it.message) })
                                    document.hasErrors = found.any { it.error }
                                    readings++
                                }
                            }
                            // The names before arguments, asked for a moment after the text stops changing, and again as it says they changed.
                            val hinting = launch {
                                kotlinx.coroutines.flow.combine(snapshotFlow { editor.revision }, server.loaded, server.hintsRefreshed) { revision, loaded, _ -> revision to loaded }.collectLatest { (revision, loaded) ->
                                    if (!loaded) return@collectLatest
                                    // Rested in real time, whatever clock the interface's own coroutines keep.
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(HINT_PAUSE_MILLIS) }
                                    val buffer = editor.buffer
                                    val found = server.hints(file, Place.START, buffer.end) ?: return@collectLatest
                                    if (editor.revision != revision) return@collectLatest
                                    // A binding given a literal has the literal's own type, plain to see, as RustRover leaves it unsaid.
                                    val shown = found.filter { !it.type || !givenLiteral(buffer.line(it.place.line), it.place.column) }
                                    marks.hints = ditto.ide.code.anchoredHints(shown.map { ditto.ide.code.CodeHint(buffer.clamp(it.place), it.text) })
                                }
                            }
                            // The counts of uses above declarations, asked for once the text rests, and again as it says they changed.
                            val counting = launch {
                                kotlinx.coroutines.flow.combine(snapshotFlow { editor.revision }, server.loaded, server.lensesRefreshed) { revision, loaded, _ -> revision to loaded }.collectLatest { (revision, loaded) ->
                                    if (!loaded || document.readOnly) return@collectLatest
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(COUNT_PAUSE_MILLIS) }
                                    val found = server.lenses(file) ?: return@collectLatest
                                    if (editor.revision != revision) return@collectLatest
                                    val buffer = editor.buffer
                                    marks.visions = ditto.ide.code.anchoredVisions(found.map { ditto.ide.code.CodeVision(buffer.clamp(it.place), usagesText(it.count), buffer.clamp(it.target)) })
                                }
                            }
                            // Its semantic tokens over the grammar's colours, as VS Code lays them: asked once it has read the
                            // workspace, after each pause in typing, as it says they changed, and as the text comes to be
                            // coloured by a grammar that takes them. Laid only over the text they were read from.
                            val colouring = launch {
                                kotlinx.coroutines.flow.combine(
                                    snapshotFlow { editor.revision to editor.styleRevision.let { if (editor.takesSemantic) SEMANTIC else if (editor.colouredByKeys) KEYS else null } },
                                    server.loaded, server.semanticRefreshes,
                                ) { text, loaded, _ -> Triple(text.first, text.second, loaded) }
                                    .collectLatest { (revision, laid, loaded) ->
                                        if (!loaded || laid == null) return@collectLatest
                                        // Rested in real time, whatever clock the interface's own coroutines keep.
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(RustAnalyzer.ASK_PAUSE_MILLIS) }
                                        val lines = server.semanticTokens(file) ?: return@collectLatest
                                        if (editor.revision != revision) return@collectLatest
                                        // Under a VS Code theme styled as the theme styles the classes; under a JetBrains scheme as its Rust keys.
                                        if (laid == SEMANTIC) editor.markSemantic(lines) else editor.mark(ditto.ide.code.languages.RustKeys.marks(lines))
                                    }
                            }
                            // A build that cannot run is said once, by its cause, as a Gradle build that cannot be read is.
                            val telling = launch {
                                server.cause.collect { found ->
                                    if (found != null && server.tell(found)) documents.log.warning("Cargo cannot build ${server.root.fileName}: $found")
                                }
                            }
                            server.ended()
                            saving.cancel()
                            showing.cancel()
                            hinting.cancel()
                            counting.cancel()
                            colouring.cancel()
                            telling.cancel()
                        }
                    } finally {
                        listening.close()
                        server.closed(file)
                        marks.problems = ditto.ide.code.Anchored.none()
                        marks.hints = ditto.ide.code.Anchored.none()
                        marks.visions = ditto.ide.code.Anchored.none()
                        document.hasErrors = false
                    }
                }
                val why = server.ended()
                if (why != said) documents.log.warning("Rust analysis of ${document.name} is off: $why")
                said = why
                delay(RustAnalyzer.RETRY_MILLIS)
            }
        }
    }

    override fun key(event: KeyEvent): Boolean = intentions.key(event) || completion.key(event) || renaming.key(event) || parameters.key(event) || expansion.key(event)

    override fun typed(text: String) {
        intentions.close()
        completion.typed(text)
        parameters.typed(text)
    }

    override fun closeCompletion() = completion.close()

    @Composable
    override fun Popups(layout: CodeLayoutInfo) {
        completion.Popup(layout)
        parameters.Popup(layout)
        expansion.Popup(layout)
        intentions.Popup(layout)
    }

    @Composable
    override fun Status() = renaming.Status()

    override val rename: () -> Unit = { renaming.start() }
    override val introduceVariable: () -> Unit = { refactoring.run(listOf("Extract into variable"), "Nothing here to introduce a variable for") }
    override val extractFunction: () -> Unit = { refactoring.run(listOf("Extract into function"), "Nothing here to extract a function from") }
    override val inline: () -> Unit = { refactoring.run(listOf("Inline variable", "Inline call", "Inline"), "Nothing here to inline") }

    /** Goes to where the Rust name at a place is declared, as rust-analyzer finds it: here, in another file, or in a crate's source. */
    override val goToDefinition: (Place) -> Unit = { place ->
        val from = documents.navigation.here()
        val revision = editor.revision
        scope.launch {
            val server = RustAnalyzer.running(document.file.path) ?: return@launch
            val found = server.definition(document.file.path, place) ?: return@launch
            if (editor.revision != revision) return@launch
            RustAnalyzer.lend(found.file, server)
            val target = if (found.file == document.file.path) document else documents.openFile(found.file.filePath) ?: return@launch
            target.editor.selectOne(target.editor.buffer.clamp(found.place))
            target.editor.reveal(centre = true)
            documents.navigation.jumped(from)
        }
    }

    override val documentation: suspend (Place) -> String? = { place -> RustAnalyzer.running(document.file.path)?.hover(document.file.path, place) }

    /** Lists the uses of the Rust name at a place across the workspace, as rust-analyzer finds them (Find Usages). */
    override val findUsages: (Place, Boolean) -> Unit = { place, _ ->
        val revision = editor.revision
        val name = nameAt(place)
        scope.launch {
            val server = RustAnalyzer.running(document.file.path) ?: return@launch
            val found = server.references(document.file.path, place)
            if (editor.revision != revision) return@launch
            val uses = usagesOf(name, found)
            if (name.isEmpty() || !documents.usages.show(uses)) {
                editor.hint = if (name.isEmpty()) "Nothing here to find the usages of" else "No usages of $name found in the project"
            }
        }
    }

    override val parameterInfo: () -> Unit = { parameters.show() }
    override val parameterInfoShown: ParameterInfo? get() = parameters.shown?.info

    /** Lists the implementations of the Rust trait, type or method at a place, as rust-analyzer finds them, or goes to the one there is. */
    override val expandMacro: (Place) -> Unit = { place -> expansion.show(place) }
    override val macroExpansionShown: MacroExpansion? get() = expansion.shown?.expansion

    override val structure: suspend () -> List<StructureNode> = {
        fun node(outline: RustAnalyzer.Server.Outline): StructureNode {
            val (mark, tint) = ProjectSymbols.rustMark(outline.kind)
            // A function's detail is its signature, `fn(side: u32) -> u32`: shown after its name as `(side: u32) -> u32`; a field's, its type.
            val detail = outline.detail?.removePrefix("pub ")?.let { if (it.startsWith("fn(")) it.removePrefix("fn") else ": $it" }
            return StructureNode(outline.name, detail, mark, tint, outline.at, outline.start, outline.end, outline.children.map(::node))
        }
        RustAnalyzer.running(document.file.path)?.outline(document.file.path).orEmpty().map(::node)
    }

    override val goToImplementation: (Place) -> Unit = { place ->
        val revision = editor.revision
        scope.launch {
            val server = RustAnalyzer.running(document.file.path) ?: return@launch
            val found = server.implementations(document.file.path, place)
            if (editor.revision != revision) return@launch
            if (!documents.usages.showImplementations(usagesOf(nameAt(place), found))) editor.hint = "No implementations found"
        }
    }

    // The word of a Rust name at [place], as the list's heading names it.
    private fun nameAt(place: Place): String = editor.text.let { text ->
        val at = editor.buffer.offsetOf(place).coerceIn(0, text.length)
        var from = at
        var to = at
        while (from > 0 && text[from - 1].let { it.isLetterOrDigit() || it == '_' }) from--
        while (to < text.length && text[to].let { it.isLetterOrDigit() || it == '_' }) to++
        text.substring(from, to)
    }

    // [spans] as the uses list shows them, in each file's text as rust-analyzer has it: an open file's as edited, another's as on disk.
    private fun usagesOf(name: String, spans: List<RustAnalyzer.Span>): Usages {
        val texts = spans.map { it.file }.distinct().associateWith { file ->
            documents.documents.firstOrNull { it.file.path == file }?.editor?.text
                ?: runCatching { java.nio.file.Files.readString(file) }.getOrNull()
        }
        val byFile = spans.groupBy { it.file }.mapNotNull { (file, found) ->
            val text = texts[file] ?: return@mapNotNull null
            val starts = lineStarts(text)
            file.filePath to found.map { offsetIn(text, starts, it.start) until offsetIn(text, starts, it.end) }
        }.toMap()
        return Usages(name, byFile, texts = texts.mapNotNull { (file, text) -> text?.let { file.filePath to it } }.toMap())
    }

    override val linkable: suspend (Place) -> Boolean = { place -> RustAnalyzer.running(document.file.path)?.definition(document.file.path, place) != null }

    override val complete: () -> Unit = { completion.offer(asked = true) }
    override val showIntentions: () -> Unit = { intentions.show() }
    override val intentionsUsable: Boolean get() = intentions.usable
    override val offered: List<String>? get() = completion.open?.offers?.map { it.label }
    override val intentionsOffered: List<String>? get() = intentions.open?.actions?.map { it.title }
    override val bulb get() = intentions.bulb

    override fun onBulb() {
        intentions.show()
    }

    override fun onBlur() = intentions.close()
}

/** Slang's problems, as slangd (shipped with dittoCODE) publishes them for the project, as VS Code's Slang extension shows them. */
private class SlangDocumentAnalysis(
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val marks: DocumentMarks,
) : DocumentAnalysis {
    private val editor: CodeEditor = document.editor

    @Composable
    override fun Run() {
        LaunchedEffect(editor, document.file) {
            val file = document.file.path
            var said: String? = null
            // A server that stops is started again, and the shader opened on it again, with its text as it is then.
            while (true) {
                val server = Slangd.start(documents.host.root.path) ?: return@LaunchedEffect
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
                if (why != said) documents.log.warning("Slang checks of ${document.name} are off: $why")
                said = why
                delay(Slangd.RETRY_MILLIS)
            }
        }
    }

    override fun key(event: KeyEvent): Boolean = false

    override fun typed(text: String) {}

    override fun closeCompletion() {}

    @Composable
    override fun Popups(layout: CodeLayoutInfo) {}

    @Composable
    override fun Status() {}
}

// Where each line of a text starts.
internal fun lineStarts(text: String): IntArray {
    val starts = ArrayList<Int>().apply { add(0) }
    text.forEachIndexed { i, c -> if (c == '\n') starts += i + 1 }
    return starts.toIntArray()
}

// The offset of a place (its column in UTF-16 units, as a language server's) in a text.
internal fun offsetIn(text: String, starts: IntArray, place: Place): Int =
    if (place.line >= starts.size) text.length else (starts[place.line] + place.column).coerceAtMost(text.length)

/** The uses as Find Usages lists them. */
internal fun KotlinColouring.Uses.listed(): Usages =
    Usages(name, byFile.mapKeys { it.key.filePath }, declared.mapKeys { it.key.filePath }, texts.mapKeys { it.key.filePath })

/**
 * Whether the binding ending at [column] of Rust [line] is given a literal there and nothing more: `= 5;`, `= 1u8;`,
 * `= 2.5;`, `= "text";`, `= 'c';`, `= true;`.
 */
internal fun givenLiteral(line: String, column: Int): Boolean = RUST_LITERAL_GIVEN.matches(line.substring(column.coerceIn(0, line.length)))

private val RUST_LITERAL_GIVEN = Regex("""\s*=\s*(-?[0-9][0-9_]*(\.[0-9_]+)?([eE][+-]?[0-9_]+)?([iu](8|16|32|64|128|size)|f32|f64)?|b?"([^"\\]|\\.)*"|b?'([^'\\]|\\.)+'|true|false)\s*;\s*(//.*)?""")
