package ditto.ide

import com.isycat.compose.ditto.Tone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.key.KeyEvent
import ditto.ide.code.CheckMemory
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.LinesText
import ditto.ide.code.Place
import ditto.ide.code.Selection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import toolkit.text.loc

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
        RunChecks(document, marks, CheckMemory.TOML_STREAM) { text ->
            if (CheckMemory.fits(text.length, CheckMemory.TOML)) {
                val schemas = schemas
                val syntax = ditto.ide.toml.TomlSyntax.read(text)
                val tables = ditto.ide.toml.TomlTables.of(syntax)
                // Its schema read on the IO threads, a download stopped once the text changes again.
                val schema = ditto.ide.schema.readingWeb { schemas.problems(syntax, tables, document.file) }
                ditto.ide.toml.TomlChecks.problems(syntax, tables, catalog, schema).map { TextProblem(it.start, it.end, it.error, it.message) }
            } else {
                ditto.ide.toml.TomlChecks.streamProblems(text).map { TextProblem(it.start, it.end, it.error, it.message) }
            }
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

    private var cachedCatalogRevision = -1L
    private var cachedCatalog: ditto.ide.toml.TomlCatalog? = null

    /** The catalog read as the text stands (cached per buffer revision to avoid reparsing on every hover), and the offset of [place] in it. */
    private fun catalogAt(place: Place): Pair<ditto.ide.toml.TomlCatalog, Int>? {
        val revision = editor.buffer.revision
        val parsed = if (cachedCatalogRevision == revision) {
            cachedCatalog
        } else {
            val next = if (!CheckMemory.fits(editor.buffer.length, CheckMemory.TOML)) null
            else ditto.ide.toml.TomlCatalog.read(ditto.ide.toml.TomlTables.of(ditto.ide.toml.TomlSyntax.read(LinesText(editor.buffer.snapshot(), editor.buffer.length))))
            cachedCatalogRevision = revision
            cachedCatalog = next
            next
        } ?: return null
        return parsed to editor.buffer.offsetOf(place)
    }

    /** Goes to the alias the reference at a place names, as IntelliJ goes from a `version.ref` to its version. */
    override val goToDefinition: ((Place) -> Unit)? get() = if (!catalog) null else { place ->
        catalogAt(place)?.let { (read, offset) -> read.definitionAt(offset)?.let { documents.jumpTo(editor, it.start) } }
    }

    /** Lists the references to the catalog's alias at a place; the person is told where there are none. */
    override val findUsages: ((Place, Boolean) -> Unit)? get() = if (!catalog) null else find@{ place, _ ->
        val (read, offset) = catalogAt(place) ?: return@find
        val found = read.aliasAt(offset)
        if (found == null) documents.tellAt(editor, "Nothing here to find the usages of".loc, Tone.Quiet) else {
            val (section, alias) = found
            val key = read.aliases(section)[alias]
            val file = document.file
            val ranges = listOfNotNull(key?.let { it.start until it.end }) + read.usages(section, alias).map { it.start + 1 until it.end - 1 }
            val uses = Usages(alias, mapOf(file to ranges), mapOf(file to setOfNotNull(key?.start)), mapOf(file to editor.text))
            if (!documents.usages.show(uses)) documents.tellAt(editor, "No usages of {name} found in this catalog".loc("name" to alias), Tone.Quiet)
        }
    }

    override val linkable: (suspend (Place) -> Boolean)? get() = if (!catalog) null else { place ->
        catalogAt(place)?.let { (read, offset) -> read.definitionAt(offset) != null } == true
    }

    // A reference's name underlined whole under Ctrl, as IntelliJ underlines a version.ref.
    override val linkAt: ((Place) -> Pair<Place, Place>?)? get() = if (!catalog) null else { place ->
        catalogAt(place)?.let { (read, offset) ->
            read.referenceAt(offset)?.takeIf { read.definitionAt(offset) != null }?.let { editor.buffer.placeOf(it.start + 1) to editor.buffer.placeOf(it.end - 1) }
        }
    }

    // The key's or value's description from the file's JSON Schema, read off the interface's thread from a snapshot of the lines.
    override val inspect: (suspend (Selection, Boolean) -> Inspection?)? get() = if (catalog) null else { at, _ ->
        val lines = editor.buffer.snapshot()
        val length = editor.buffer.length
        val offset = editor.buffer.offsetOf(at.start)
        withContext(Dispatchers.Default) {
            schemas.hover(LinesText(lines, length, coroutineContext[Job]), offset, document.file)?.let { Inspection(documentation = it) }
        }
    }
}
