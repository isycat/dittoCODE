package ditto.ide

import com.isycat.compose.ditto.Tone
import ditto.ide.code.startsPrograms
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.KeyEvent
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeMark
import ditto.ide.code.CodeThemes
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.lsp.LanguageServerClient
import ditto.ide.lsp.ServerAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import toolkit.text.loc

/** How long after a document opens the counts of uses above its declarations are asked for, in milliseconds. */
private const val COUNT_PAUSE_MILLIS = 400L

/**
 * How long an edited text rests before they are asked for again, in milliseconds: each count is a search of the workspace
 * that rust-analyzer does not stop midway, and one under way as typing goes on holds the next completion up by half a
 * second. The counts there are stay in sight meanwhile.
 */
private const val RECOUNT_PAUSE_MILLIS = 2_000L

/** How long the caret rests before the uses of the name under it are asked for, in milliseconds. */
private const val USES_PAUSE_MILLIS = 40L

/** How long the text rests before the names before its arguments are asked for again, in milliseconds. */
private const val HINT_PAUSE_MILLIS = 150L

// How a server's semantic tokens are laid on: as semantic classes a VS Code theme styles, or as a JetBrains scheme's keys.
private const val SEMANTIC = 0
private const val KEYS = 1

/**
 * A document as its language server analyses it ([ServerAccess]: rust-analyzer for Rust, a plugin's server for its
 * language): its problems as the server gives them, completion, hover, go to definition, Find Usages, implementations,
 * File Structure, Parameter Info, the uses at the caret, hints, usage counts, Alt+Enter's actions, the refactorings and
 * Rename, each where the server answers it, as VS Code's client asks for them.
 */
class ServerDocumentAnalysis(
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val scope: CoroutineScope,
    private val marks: DocumentMarks,
    private val access: ServerAccess,
) : DocumentAnalysis {
    private val editor: CodeEditor = document.editor
    private val completion = ServerCompletion(editor, document, scope) { access.running(document.file) }
    private val parameters = ParameterInfoState(editor, scope) { place -> access.running(document.file)?.parameterInfo(document.file, place) }
    private val renaming = InPlaceRename(editor, document, documents, scope, ServerRename(editor, document, documents, scope, access))
    // Counts the times the server's reading of the file changed (its problems came): what the actions and the uses at the caret follow.
    private var readings by androidx.compose.runtime.mutableIntStateOf(0)
    private val expansion = MacroExpansionState(editor, scope) { place ->
        access.running(document.file)?.let { access.expandMacro(it, document.file, place) }?.let { (name, code) -> MacroExpansion(name, code, editor.language) }
    }
    private val intentionSource = ServerIntentionSource(editor, document, documents, access, expand = { expansion.show(it) }) { readings }
    private val intentions = IntentionsUi(editor, document, documents, scope, intentionSource) { completion.open != null || renaming.renaming != null }
    private val refactoring = ServerRefactoring(editor, document, documents, scope, access, intentionSource) { renaming.start() }

    @Composable
    override fun Run() {
        LaunchedEffect(completion) { completion.follow() }
        LaunchedEffect(renaming) { renaming.follow() }
        LaunchedEffect(expansion) { expansion.follow() }
        LaunchedEffect(parameters) { parameters.follow() }
        LaunchedEffect(intentions) { intentions.follow() }
        // The uses of the name at the caret, read and written, with a tick for each on the scrollbar, as Kotlin's are.
        LaunchedEffect(editor, document.file) {
            val file = document.file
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
                val server = access.running(file) ?: return@collectLatest
                // No answer is none: marks of the name the caret left must not stay.
                val found = server.uses(file, primary.caret).orEmpty()
                if (editor.revision != revision) return@collectLatest
                val buffer = editor.buffer
                val uses = found.map { ditto.ide.code.kotlin.KotlinOccurrence(buffer.offsetOf(buffer.clamp(it.start)), buffer.offsetOf(buffer.clamp(it.end)), it.write) }.sortedBy { it.start }
                // Marked by a theme's keys where it colours by them; painted in its word highlight where a grammar colours the text.
                if (theme.second) {
                    editor.uses = null
                    editor.markOver(ditto.ide.code.kotlin.KotlinOccurrenceMarks.byLine(uses, buffer::placeOf))
                } else {
                    editor.markOver(emptyMap())
                    editor.uses = ditto.ide.code.FoundMatches(uses.map { it.start }.toIntArray(), uses.map { it.end }.toIntArray(), -1, revision)
                }
                marks.stripes = uses.map { use -> buffer.placeOf(use.start).let { ditto.ide.code.CodeStripe(it.line, ditto.ide.code.kotlin.KotlinOccurrenceMarks.keyOf(use), it.column) } }
            }
        }
        LaunchedEffect(editor, document.file) {
            val file = document.file
            var said: String? = null
            // A server that stops is started again, and the document opened on it again, with its text as it is then.
            while (true) {
                val server = access.start(file, documents) ?: return@LaunchedEffect
                if (server.started()) {
                    // Opened once across split views sharing the file's buffer, then told each change once on this thread.
                    val followed = server.follow(file, editor.buffer)
                    try {
                        coroutineScope {
                            // Saved, the server is told once (rust-analyzer then runs `cargo check` over the workspace), as VS Code's client tells it.
                            val saving = launch { snapshotFlow { document.savedText }.drop(1).collect { followed.saved(it) } }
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
                                val opened = editor.revision
                                kotlinx.coroutines.flow.combine(snapshotFlow { editor.revision }, server.loaded, server.lensesRefreshed) { revision, loaded, _ -> revision to loaded }.collectLatest { (revision, loaded) ->
                                    if (!loaded || document.readOnly) return@collectLatest
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(if (revision == opened) COUNT_PAUSE_MILLIS else RECOUNT_PAUSE_MILLIS) }
                                    val found = access.lenses(server, file) ?: return@collectLatest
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
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(LanguageServerClient.ASK_PAUSE_MILLIS) }
                                        val lines = server.semanticTokens(file) ?: return@collectLatest
                                        if (editor.revision != revision) return@collectLatest
                                        // Under a VS Code theme styled as the theme styles the classes; under a JetBrains scheme as the language's keys, where it has them.
                                        if (laid == SEMANTIC) editor.markSemantic(lines) else editor.mark(access.keyMarks(lines) ?: return@collectLatest)
                                    }
                            }
                            // What else the language follows on its server (a build's cause, said once).
                            val telling = launch { access.follow(server, documents) }
                            server.ended()
                            saving.cancel()
                            showing.cancel()
                            hinting.cancel()
                            counting.cancel()
                            colouring.cancel()
                            telling.cancel()
                        }
                    } finally {
                        val closedLast = followed.release()
                        if (closedLast) {
                            marks.problems = ditto.ide.code.Anchored.none()
                            marks.hints = ditto.ide.code.Anchored.none()
                            marks.visions = ditto.ide.code.Anchored.none()
                            document.hasErrors = false
                        }
                    }
                }
                val why = server.ended()
                if (why != said) {
                    if (server.installed) documents.tell("${access.analysisName} of ${document.name} is off: $why", Tone.Failed, document)
                    // Nothing failed: said once for all the language's files, and it goes by itself. A page can install nothing: the log has it.
                    else if (documents.data(TOLD_MISSING).add(access.analysisName)) "${access.analysisName} is off: $why".let { text ->
                        if (startsPrograms) documents.tell(text, Tone.Quiet, document) else documents.log.info(text)
                    }
                }
                said = why
                delay(access.retryMillis)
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
    override val introduceVariable: () -> Unit = { refactoring.run(listOf("Extract into variable"), "Nothing here to introduce a variable for".loc) }
    override val extractFunction: () -> Unit = { refactoring.run(listOf("Extract into function"), "Nothing here to extract a function from".loc) }
    override val inline: () -> Unit = { refactoring.run(listOf("Inline variable", "Inline call", "Inline"), "Nothing here to inline".loc) }

    /** Goes to where the name at a place is declared, as the server finds it: here, in another file, or in a library's source. */
    override val goToDefinition: (Place) -> Unit = { place ->
        val from = documents.navigation.here()
        val revision = editor.revision
        scope.launch {
            val server = access.running(document.file) ?: return@launch
            val found = server.definition(document.file, place) ?: return@launch
            if (editor.revision != revision) return@launch
            access.lend(found.file, server)
            val target = if (found.file == document.file) document else documents.openFile(found.file) ?: return@launch
            target.editor.selectOne(target.editor.buffer.clamp(found.place))
            target.editor.reveal(centre = true)
            documents.navigation.jumped(from)
        }
    }

    override val inspect: suspend (Selection, Boolean) -> Inspection? = { at, _ -> access.running(document.file)?.inspect(document.file, at.start) }

    /** Lists the uses of the name at a place across the project, as the server finds them (Find Usages). */
    override val findUsages: (Place, Boolean) -> Unit = { place, _ ->
        val revision = editor.revision
        val name = nameAt(place)
        scope.launch {
            val server = access.running(document.file) ?: return@launch
            val found = server.references(document.file, place)
            if (editor.revision != revision) return@launch
            val uses = usagesOf(name, found)
            if (name.isEmpty() || !documents.usages.show(uses)) {
                documents.tellAt(editor, if (name.isEmpty()) "Nothing here to find the usages of".loc else "No usages of {name} found in the project".loc("name" to name), Tone.Quiet)
            }
        }
    }

    override val parameterInfo: () -> Unit = { parameters.show() }
    override val parameterInfoShown: ParameterInfo? get() = parameters.shown?.info

    /** Lists the implementations of the type or method at a place, as the server finds them, or goes to the one there is. */
    override val expandMacro: (Place) -> Unit = { place -> expansion.show(place) }
    override val macroExpansionShown: MacroExpansion? get() = expansion.shown?.expansion

    override val structure: suspend () -> List<StructureNode> = {
        fun node(outline: ditto.ide.lsp.Outline): StructureNode {
            val (mark, tint) = symbolMark(outline.kind)
            // A function's detail is its signature, `fn(side: u32) -> u32`: shown after its name as `(side: u32) -> u32`; a field's, its type.
            val detail = outline.detail?.removePrefix("pub ")?.let { if (it.startsWith("fn(")) it.removePrefix("fn") else ": $it" }
            return StructureNode(outline.name, detail, mark, tint, outline.at, outline.start, outline.end, outline.children.map(::node))
        }
        access.running(document.file)?.outline(document.file).orEmpty().map(::node)
    }

    override val goToImplementation: (Place) -> Unit = { place ->
        val revision = editor.revision
        scope.launch {
            val server = access.running(document.file) ?: return@launch
            val found = server.implementations(document.file, place)
            if (editor.revision != revision) return@launch
            if (!documents.usages.showImplementations(usagesOf(nameAt(place), found))) documents.tellAt(editor, "No implementations found".loc, Tone.Quiet)
        }
    }

    // The word of the name at [place], as the list's heading names it.
    private fun nameAt(place: Place): String {
        val line = editor.buffer.line(place.line.coerceIn(0, editor.buffer.lineCount - 1))
        val at = place.column.coerceIn(0, line.length)
        var from = at
        var to = at
        while (from > 0 && line[from - 1].let { it.isLetterOrDigit() || it == '_' }) from--
        while (to < line.length && line[to].let { it.isLetterOrDigit() || it == '_' }) to++
        return line.substring(from, to)
    }

    // [spans] as the uses list shows them, in each file's text as the server has it: an open file's as edited, another's as on disk.
    private fun usagesOf(name: String, spans: List<ditto.ide.lsp.Span>): Usages {
        val texts = spans.map { it.file }.distinct().associateWith { file ->
            documents.documents.firstOrNull { it.file == file }?.editor?.text
                ?: Disk.text(file)
        }
        val byFile = spans.groupBy { it.file }.mapNotNull { (file, found) ->
            val text = texts[file] ?: return@mapNotNull null
            val starts = lineStarts(text)
            file to found.map { offsetIn(text, starts, it.start) until offsetIn(text, starts, it.end) }
        }.toMap()
        return Usages(name, byFile, texts = texts.mapNotNull { (file, text) -> text?.let { file to it } }.toMap())
    }

    override val linkable: suspend (Place) -> Boolean = { place -> access.running(document.file)?.definition(document.file, place) != null }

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

/** A protocol SymbolKind's letter and colour, as the completion list and File Structure mark its kinds. */
internal fun symbolMark(kind: Int): Pair<String, androidx.compose.ui.graphics.Color> = when (kind) {
    5, 23 -> "S" to androidx.compose.ui.graphics.Color(0xFF6FD0C5) // class, struct
    11 -> "T" to androidx.compose.ui.graphics.Color(0xFF6FD0C5) // interface: a trait
    10 -> "E" to androidx.compose.ui.graphics.Color(0xFF6FD0C5) // enum
    26 -> "T" to androidx.compose.ui.graphics.Color(0xFF6FD0C5) // type parameter, type alias
    6, 9, 12 -> "f" to androidx.compose.ui.graphics.Color(0xFFC59BFF) // method, constructor, function
    7, 8 -> "p" to androidx.compose.ui.graphics.Color(0xFFE8C46A) // property, field
    22 -> "e" to androidx.compose.ui.graphics.Color(0xFFF2B07A) // enum member
    13 -> "v" to androidx.compose.ui.graphics.Color(0xFF8AB4FF) // variable
    14 -> "c" to androidx.compose.ui.graphics.Color(0xFFE8C46A) // constant
    2, 3, 4 -> "m" to androidx.compose.ui.graphics.Color(0xFF6FD0C5) // module, namespace, package
    19 -> "i" to androidx.compose.ui.graphics.Color(0xFF6FD0C5) // object: an impl block
    else -> "·" to androidx.compose.ui.graphics.Color(0xFFA3A7B3)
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

/**
 * Whether the binding ending at [column] of Rust [line] is given a literal there and nothing more: `= 5;`, `= 1u8;`,
 * `= 2.5;`, `= "text";`, `= 'c';`, `= true;`.
 */
internal fun givenLiteral(line: String, column: Int): Boolean = RUST_LITERAL_GIVEN.matches(line.substring(column.coerceIn(0, line.length)))

private val RUST_LITERAL_GIVEN = Regex("""\s*=\s*(-?[0-9][0-9_]*(\.[0-9_]+)?([eE][+-]?[0-9_]+)?([iu](8|16|32|64|128|size)|f32|f64)?|b?"([^"\\]|\\.)*"|b?'([^'\\]|\\.)+'|true|false)\s*;\s*(//.*)?""")

/** The analyses whose server is not installed, each told of once. */
private val TOLD_MISSING = DocumentsData { HashSet<String>() }
