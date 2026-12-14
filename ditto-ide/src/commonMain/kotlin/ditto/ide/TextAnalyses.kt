package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.KeyEvent
import ditto.ide.code.Anchored
import ditto.ide.code.CheckMemory
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeMark
import ditto.ide.code.CodeViewState
import ditto.ide.code.LinesText
import ditto.ide.code.Place
import ditto.ide.code.anchoredMarks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** A problem a language's own checks find in its text (TOML's, JSON's): from [start] to [end], offsets of the text. */
internal class TextProblem(val start: Int, val end: Int, val error: Boolean, val message: String)

/**
 * Runs [checks] over [document]'s text a moment after it stops changing, as the fold regions are read, away from the
 * interface's thread: the lines read where they lie, the pass stopped once the text changes again; its problems go to
 * [marks]. A text too large for [memory] is not checked.
 */
@Composable
internal fun RunChecks(document: CodeDocument, marks: DocumentMarks, memory: Int, checks: suspend (LinesText) -> List<TextProblem>) {
    val editor = document.editor
    LaunchedEffect(editor, document.file) {
        try {
            var first = true
            snapshotFlow { editor.revision }.collectLatest { revision ->
                if (!first) delay(CodeViewState.FOLD_PAUSE_MILLIS)
                first = false
                val lines = editor.buffer.snapshot()
                val length = editor.buffer.length
                if (!CheckMemory.fits(length, memory)) {
                    marks.problems = Anchored.none()
                    document.hasErrors = false
                    return@collectLatest
                }
                val found = withContext(Dispatchers.Default) { checks(LinesText(lines, length, coroutineContext[Job])) }
                if (editor.revision != revision) return@collectLatest
                val buffer = editor.buffer
                marks.problems = anchoredMarks(found.map { CodeMark(buffer.placeOf(it.start.coerceIn(0, length)), buffer.placeOf(it.end.coerceIn(0, length)), it.error, it.message) })
                document.hasErrors = found.any { it.error }
            }
        } finally {
            // No longer the language checked (its language changed), its marks go.
            marks.problems = Anchored.none()
            document.hasErrors = false
        }
    }
}

/** An analysis with nothing of its own beyond what it says: no keys, popups or status. */
internal abstract class PlainAnalysis : DocumentAnalysis {
    override fun key(event: KeyEvent): Boolean = false
    override fun typed(text: String) {}
    override fun closeCompletion() {}

    @Composable
    override fun Popups(layout: CodeLayoutInfo) {}

    @Composable
    override fun Status() {}
}

/** An analysis whose completion is [completion]: a list of words, opened as one is typed or with Ctrl+Space. */
internal abstract class WordsAnalysis(private val completion: WordCompletion) : PlainAnalysis() {
    @Composable
    protected fun RunCompletion() {
        LaunchedEffect(completion) { completion.follow() }
    }

    override fun key(event: KeyEvent): Boolean = completion.key(event)
    override fun typed(text: String) = completion.typed(text)
    override fun closeCompletion() = completion.close()
    override val complete: () -> Unit get() = completion::offer
    override val offered: List<String>? get() = completion.open?.offers?.map { it.text }

    @Composable
    override fun Popups(layout: CodeLayoutInfo) = completion.Popup(layout)
}

/** Selects [offset] of [editor]'s text, centred, as a jump the navigation's history can go back from. */
internal fun CodeDocuments.jumpTo(editor: CodeEditor, offset: Int) {
    val from = navigation.here()
    editor.selectOne(editor.buffer.placeOf(offset))
    editor.reveal(centre = true)
    navigation.jumped(from)
}

/** JSON's problems, as VS Code's JSON checks them. */
internal class JsonAnalysis(private val document: CodeDocument, private val marks: DocumentMarks) : PlainAnalysis() {
    @Composable
    override fun Run() = RunChecks(document, marks, CheckMemory.JSON) { text ->
        val comments = ditto.ide.code.languages.JsonChecks.allowsComments(document.file.toString())
        ditto.ide.code.languages.JsonChecks.problems(text.toString(), comments).map { TextProblem(it.start, it.end, it.error, it.message) }
    }
}

/** YAML's problems, and an alias's anchor completed after `*` and gone to, as IntelliJ's YAML has them. */
internal class YamlAnalysis(
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val marks: DocumentMarks,
) : WordsAnalysis(WordCompletion.yamlAliases(document.editor)) {
    private val editor = document.editor

    @Composable
    override fun Run() {
        RunChecks(document, marks, CheckMemory.YAML) { text ->
            ditto.ide.yaml.YamlChecks.problems(text.toString()).map { TextProblem(it.start, it.end, it.error, it.message) }
        }
        RunCompletion()
    }

    private fun anchorAt(place: Place) = ditto.ide.yaml.YamlAnchors.definitionAt(editor.text, editor.buffer.offsetOf(place))

    override val goToDefinition: (Place) -> Unit get() = { place -> anchorAt(place)?.let { documents.jumpTo(editor, it.start) } }

    override val linkable: suspend (Place) -> Boolean get() = { place -> anchorAt(place) != null }

    // An alias's name underlined whole, its `*` left out.
    override val linkAt: (Place) -> Pair<Place, Place>? get() = { place ->
        ditto.ide.yaml.YamlAnchors.aliasRange(editor.text, editor.buffer.offsetOf(place))?.let { editor.buffer.placeOf(it.first) to editor.buffer.placeOf(it.last + 1) }
    }
}

/**
 * TOML's problems (its schema's among them, read from the web the first time, as Taplo reads it), completion and hover
 * from its JSON Schema; in a Gradle version catalog, its references resolved, completed and found, as IntelliJ's Gradle
 * plugin has them.
 */
internal class TomlAnalysis(
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val marks: DocumentMarks,
) : PlainAnalysis() {
    private val editor = document.editor
    private val catalog = ditto.ide.toml.TomlCatalog.isCatalog(document.file.name)
    private val schemas get() = ditto.ide.toml.TomlSchemas.of(documents.host.root)
    private val completion = TomlCompletion(editor) { text, offset ->
        if (catalog) TomlCompletion.catalog(text, offset) else TomlCompletion.schema(schemas.offers(text, offset, document.file))
    }

    @Composable
    override fun Run() {
        RunChecks(document, marks, CheckMemory.TOML) { text ->
            val schemas = schemas
            val syntax = ditto.ide.toml.TomlSyntax.read(text)
            val tables = ditto.ide.toml.TomlTables.of(syntax)
            // Its schema read on the IO threads, a download stopped once the text changes again.
            val schema = interruptible { schemas.problems(syntax, tables, document.file) }
            ditto.ide.toml.TomlChecks.problems(syntax, tables, catalog, schema).map { TextProblem(it.start, it.end, it.error, it.message) }
        }
        LaunchedEffect(completion) { completion.follow() }
    }

    override fun key(event: KeyEvent): Boolean = completion.key(event)
    override fun typed(text: String) = completion.typed(text)
    override fun closeCompletion() = completion.close()
    override val complete: () -> Unit get() = completion::offer
    override val offered: List<String>? get() = completion.open?.offers?.map { it.label }

    @Composable
    override fun Popups(layout: CodeLayoutInfo) = completion.Popup(layout)

    /** The catalog read as the text stands, and the offset of [place] in it. */
    private fun catalogAt(place: Place): Pair<ditto.ide.toml.TomlCatalog, Int> =
        ditto.ide.toml.TomlCatalog.read(ditto.ide.toml.TomlTables.of(ditto.ide.toml.TomlSyntax.read(editor.text))) to editor.buffer.offsetOf(place)

    /** Goes to the alias the reference at a place names, as IntelliJ goes from a `version.ref` to its version. */
    override val goToDefinition: ((Place) -> Unit)? get() = if (!catalog) null else { place ->
        val (read, offset) = catalogAt(place)
        read.definitionAt(offset)?.let { documents.jumpTo(editor, it.start) }
    }

    /** Lists the references to the catalog's alias at a place; a hint says where there are none. */
    override val findUsages: ((Place, Boolean) -> Unit)? get() = if (!catalog) null else { place, _ ->
        val (read, offset) = catalogAt(place)
        val found = read.aliasAt(offset)
        if (found == null) editor.hint = "Nothing here to find the usages of" else {
            val (section, alias) = found
            val key = read.aliases(section)[alias]
            val file = document.file
            val ranges = listOfNotNull(key?.let { it.start until it.end }) + read.usages(section, alias).map { it.start + 1 until it.end - 1 }
            val uses = Usages(alias, mapOf(file to ranges), mapOf(file to setOfNotNull(key?.start)), mapOf(file to editor.text))
            if (!documents.usages.show(uses)) editor.hint = "No usages of $alias found in this catalog"
        }
    }

    override val linkable: (suspend (Place) -> Boolean)? get() = if (!catalog) null else { place ->
        catalogAt(place).let { (read, offset) -> read.definitionAt(offset) != null }
    }

    // A reference's name underlined whole under Ctrl, as IntelliJ underlines a version.ref.
    override val linkAt: ((Place) -> Pair<Place, Place>?)? get() = if (!catalog) null else { place ->
        catalogAt(place).let { (read, offset) ->
            read.referenceAt(offset)?.takeIf { read.definitionAt(offset) != null }?.let { editor.buffer.placeOf(it.start + 1) to editor.buffer.placeOf(it.end - 1) }
        }
    }

    // The key's or value's description from the file's JSON Schema, read off the interface's thread from a snapshot of the lines.
    override val documentation: (suspend (Place) -> String?)? get() = if (catalog) null else { place ->
        val lines = editor.buffer.snapshot()
        val length = editor.buffer.length
        val offset = editor.buffer.offsetOf(place)
        withContext(Dispatchers.Default) {
            schemas.hover(LinesText(lines, length, coroutineContext[Job]), offset, document.file)
        }
    }
}

/** Markdown: its links followed with Ctrl+click and underlined whole under Ctrl, the bar over a selection. */
internal class MarkdownAnalysis(private val document: CodeDocument, private val documents: CodeDocuments) : PlainAnalysis() {
    private val editor = document.editor

    @Composable
    override fun Run() {}

    override val followLink: (Place) -> Unit get() = { place ->
        ditto.ide.code.MarkdownLinks.destinationAt(editor.buffer.line(place.line), place.column)?.let { documents.follow(document, it) }
    }

    // The bar over a selection, as over the live view.
    @Composable
    override fun Popups(layout: CodeLayoutInfo) = MarkdownBar(LocalCodePanel.current, layout)

    override val linkAt: (Place) -> Pair<Place, Place>? get() = { place ->
        ditto.ide.code.MarkdownLinks.rangeAt(editor.buffer.line(place.line), place.column)?.let { Place(place.line, it.first) to Place(place.line, it.last + 1) }
    }
}
