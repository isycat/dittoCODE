package ditto.ide.module

import toolkit.text.loc
import toolkit.files.filePath
import toolkit.files.path
import toolkit.appshell.keys.of
import toolkit.files.FilePath
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.vector.ImageVector
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.TextDocument
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentPanel
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.ProjectFindState
import toolkit.ui.model.UndoStack
import java.nio.file.Path
import java.util.IdentityHashMap

/**
 * The IDE's code documents in one host's [context]: every text file opened there, one [CodeDocuments] over the host's
 * workspace (the directory it works in; the person's home where it names none), its Find in Files, and each document's
 * tab ([IdeTab]), as the host's [IdeCodeHost] says where it gives one. Made once for a context ([of]) and closed with it.
 */
class IdeCode private constructor(private val context: DocumentContext) : AutoCloseable {
    private val tabsOf = IdentityHashMap<CodeDocument, IdeTab>()

    // Code that is part of a document of another kind ([adopt]), which shows that document.
    private val adopted = IdentityHashMap<CodeDocument, EditorDocument>()

    // Asked for once it is needed, not as the code is made: the host's service may itself be what makes it.
    private val hosting: IdeCodeHost? by lazy { context.service(IdeCodeHost::class) }

    /** The code documents open, each in its tab. */
    val tabs: List<IdeTab> get() = tabsOf.values.toList()

    /** The directory the documents are of: paths show from it, and Find in Files searches it. */
    val root: Path get() = (hosting?.root ?: context.workspace?.path ?: Path.of(System.getProperty("user.home"))).toAbsolutePath().normalize()

    private val log = object : CodeLog {
        override fun info(message: String) = context.log.info(message)
        override fun warning(message: String) = context.log.warning(message)
        override fun error(message: String, failure: Throwable?) = context.log.error(message, failure)
    }

    /** Find in Files over the workspace. */
    val projectFind: ProjectFindState = ProjectFindState(
        { root },
        { documents.openTexts() + hosting?.otherTexts().orEmpty() },
        { hit -> hosting?.openMatch(hit.file, hit.line + 1, hit.column + 1) ?: codeOf(hit.file)?.editor },
    ) { jump ->
        documents.navigation.jump(jump)
    }

    val documents: CodeDocuments = CodeDocuments(object : CodeHost {
        override val root: Path get() = this@IdeCode.root
        // A file's module comes from its build (Gradle); else, in a directory, its sources (`src`, or the directory itself),
        // else the directory the file is in.
        override val sourceDirectory: Path? get() = hosting?.sourceDirectory ?: context.workspace?.path?.let(IdeDirectory::sourceDirectoryOf)
        override val log: CodeLog get() = this@IdeCode.log
        override fun show(document: CodeDocument) = context.show(documentOf(document))
        override fun keptFromView(file: Path): String? = hosting?.keptFromView(file)
        override val projectFind: ProjectFindState get() = this@IdeCode.projectFind
        override fun kept(document: CodeDocument) = context.keep(document.file.filePath)
        // The documents' keys run from the person's keymap, as they bound them.
        override val keys = ditto.ide.DocumentKeys(context::keys) { action, event -> toolkit.appshell.keys.KeyChord.of(event)?.let { context.runs(action, it) } ?: false }
    })

    /**
     * [file]'s document in its tab, opened where it is not open, its code taking the keyboard but for a preview's
     * ([previewing]); null where it is not text, or too large.
     */
    fun open(file: Path): EditorDocument? {
        val wanted = file.toAbsolutePath().normalize()
        val quiet = previewing == wanted
        if (quiet) previewing = null
        return codeOf(wanted, takeKeys = !quiet)?.let(::documentOf)
    }

    /**
     * A new document, never saved, in its tab: "Untitled-1", the next number free among those open, offered first to
     * Save as in the workspace, else the person's documents directory.
     */
    fun untitled(): EditorDocument {
        val taken = documents.documents.filter { it.untitled }.map { it.name }.toSet()
        val name = generateSequence(1) { it + 1 }.map { "Untitled-$it" }.first { it !in taken }
        val directory = context.workspace?.path ?: com.isycat.editormodule.documentsDirectory()
        // Its text takes the keyboard as it shows, so what is typed next goes in it.
        return tabOf(documents.untitled(name, directory.resolve(name)).also { it.takeKeyboard() })
    }

    /** The document [document] shows in: the one it is the code of ([adopt]), else its tab. */
    fun documentOf(document: CodeDocument): EditorDocument = adopted[document] ?: tabOf(document)

    /** [file]'s code document, opened, or the one open, as the host says it opens ([IdeCodeHost.opening], [IdeCodeHost.readOnly]). */
    private fun codeOf(file: Path, takeKeys: Boolean = true): CodeDocument? {
        val wanted = file.toAbsolutePath().normalize()
        hosting?.let { hosting ->
            if (documents.documents.none { it.file == wanted }) hosting.opening(wanted)
            if (hosting.readOnly(wanted)) return documents.openFile(wanted, readOnly = true, takeKeys = takeKeys)
        }
        return documents.openFile(wanted, takeKeys = takeKeys)
    }

    /**
     * [text] of [file] as the code of [tab], a document of another kind that shows its file its own way beside its code
     * (a particle effect's dials): [saved] what its file holds, kept by [store]. Going to the file (Find in Files, a
     * definition) shows [tab]; closing the code document lets go of it.
     */
    fun adopt(path: String, text: String, saved: String, file: Path, encoding: ditto.ide.TextEncoding, store: ditto.ide.TextStore, tab: EditorDocument): CodeDocument {
        val document = documents.adopt(path, text, saved, file, encoding, object : ditto.ide.TextStore by store {
            override fun closed(document: CodeDocument) {
                adopted.remove(document)
                store.closed(document)
            }
        })
        adopted[document] = tab
        return document
    }

    /** The file a preview asked for ([preview]), which opens leaving the keyboard where it is: a click in the files keeps it there. */
    @Volatile
    private var previewing: Path? = null

    /** Opens [file] in the host's preview tab, the keyboard staying where it is, as a click on it in the files does. */
    fun preview(file: Path) {
        val wanted = file.toAbsolutePath().normalize()
        previewing = wanted.takeIf { tabs.none { it.file.path == wanted } }
        context.preview(file.filePath)
    }

    /** [document]'s tab, made the first time it is asked for. */
    fun tabOf(document: CodeDocument): IdeTab = tabsOf.getOrPut(document) { hosting?.tab(this, document) ?: IdeTab(this, document) }

    internal fun closed(tab: IdeTab) {
        tabsOf.remove(tab.document)
    }

    override fun close() = documents.close()

    companion object {
        /** The code documents of [context], made the first time they are asked for. */
        fun of(context: DocumentContext): IdeCode = context.shared(IdeCode::class) { IdeCode(context) }
    }
}

/** A text file open in a host, as one of its documents: the IDE's code document, in its tab; a host's own kind of tab is one ([IdeCodeHost.tab]). */
open class IdeTab(private val code: IdeCode, val document: CodeDocument) : TextDocument, ditto.ide.structure.StructuredText {
    override val file: FilePath get() = document.file.filePath
    override val untitled: Boolean get() = document.untitled
    override val title: String get() = document.name
    override val tip: String get() = document.path
    override val icon: ImageVector? get() = toolkit.ui.Icons.Code
    override val dirty: Boolean get() = document.dirty
    override val undo: UndoStack get() = document.undo
    override val text: String get() = document.text
    override val savedText: String get() = document.saved
    override val hasErrors: Boolean get() = document.hasErrors
    override val caret: Int get() = document.editor.buffer.offsetOf(document.editor.primary.caret)

    override fun takeKeyboard() = document.takeKeyboard()

    override val provider: ditto.ide.structure.StructureProvider? get() = document.editor.language.structure
    override val revision: Long get() = document.editor.revision
    override val caretOffset: Int get() = caret

    override fun textSnapshot(): CharSequence = document.editor.buffer.let { ditto.ide.code.LinesText(it.snapshot(), it.length) }

    override fun goTo(node: ditto.ide.structure.StructureNode, focus: Boolean) {
        // The caret before its name, nothing selected, as IntelliJ and VS Code go to a node.
        select(node.nameStart, 0)
        if (focus) takeKeyboard()
    }

    override val name: String get() = document.name

    // The problems as last given to the structure view, kept until the marks or their places change.
    private var given: Triple<Any, Int, List<ditto.ide.structure.StructureProblem>>? = null

    override val problems: List<ditto.ide.structure.StructureProblem>
        get() {
            val marks = document.problems
            // Read as state, so the view reads them again as an edit moves them.
            val version = marks.version
            given?.let { (was, at, list) -> if (was === marks && at == version) return list }
            val buffer = document.editor.buffer
            return marks.toList().map { ditto.ide.structure.StructureProblem(buffer.offsetOf(it.start), buffer.offsetOf(it.end), it.error) }
                .also { given = Triple(marks, version, it) }
        }

    override fun select(offset: Int, length: Int) {
        val editor = document.editor
        val end = editor.buffer.offsetOf(editor.buffer.end)
        val from = offset.coerceIn(0, end)
        editor.selectOne(editor.buffer.placeOf(from), editor.buffer.placeOf((from + length.coerceAtLeast(0)).coerceAtMost(end)))
        editor.reveal(centre = true)
    }

    override fun type(offset: Int, length: Int, replacement: String): Boolean {
        val editor = document.editor
        val buffer = editor.buffer
        val end = buffer.offsetOf(buffer.end)
        val from = offset.coerceIn(0, end)
        val to = (from + length.coerceAtLeast(0)).coerceAtMost(end)
        // The caret after what was typed, as typing leaves it.
        val start = buffer.placeOf(from)
        val lines = replacement.count { it == '\n' }
        val after = if (lines == 0) ditto.ide.code.Place(start.line, start.column + replacement.length)
        else ditto.ide.code.Place(start.line + lines, replacement.length - replacement.lastIndexOf('\n') - 1)
        val typed = editor.change(
            ditto.ide.code.EditKind.TYPING,
            listOf(ditto.ide.code.CodeEditor.Replacement(buffer.placeOf(from), buffer.placeOf(to), replacement)),
            listOf(ditto.ide.code.Selection(after, after)),
        )
        if (typed) editor.reveal(centre = true)
        return typed
    }

    /** The tab's keys, as every host of the code editors has them ([ditto.ide.IdeKeys.actionsOf]), heard while its text has the keyboard. */
    override val keyActions: List<toolkit.appshell.keys.KeyAction> get() = document.keyActions

    /** A document with a file writes it itself, as Save and closing its tab ask; whether its file then holds it all. */
    override suspend fun saveAndWait(): com.isycat.editormodule.extension.SaveOutcome = try {
        // Its text as it stood was written: what is typed meanwhile is the next save's.
        val written = code.documents.saveSoon(document)?.await() ?: !dirty
        if (!written) com.isycat.editormodule.extension.SaveOutcome.NotSaved("{file} still has changes its file does not hold".loc("file" to title))
        else com.isycat.editormodule.extension.SaveOutcome.Saved
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        com.isycat.editormodule.extension.SaveOutcome.NotSaved(failure.message ?: failure::class.simpleName ?: "its save failed".loc)
    }

    /** Saving by itself writes the text as typed, never formatted under the caret. */
    override suspend fun saveByItself(): com.isycat.editormodule.extension.SaveOutcome = try {
        if (!code.documents.autoSaveAndWait(document)) com.isycat.editormodule.extension.SaveOutcome.NotSaved("{file} still has changes its file does not hold".loc("file" to title))
        else com.isycat.editormodule.extension.SaveOutcome.Saved
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        com.isycat.editormodule.extension.SaveOutcome.NotSaved(failure.message ?: failure::class.simpleName ?: "its save failed".loc)
    }

    /** One never saved is written where Save as asks, and is that file's from then on; one with a file saves itself. */
    override fun snapshot(): com.isycat.editormodule.extension.DocumentSnapshot? {
        if (!document.untitled) return null
        val text = document.text
        return com.isycat.editormodule.extension.TextSnapshot(text) { file -> code.documents.savedAs(document, file.path, text) }
    }

    @Composable
    override fun Content(modifier: Modifier) = CodeDocumentPanel(code.documents, document, modifier.mouseNavigation(code))

    override fun close() {
        document.close()
        code.closed(this)
    }
}

/** The mouse's back and forward buttons go back and forward through where jumps left the caret, as in IntelliJ IDEA. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun Modifier.mouseNavigation(code: IdeCode): Modifier = pointerInput(code) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (event.type != androidx.compose.ui.input.pointer.PointerEventType.Press) continue
            when (event.button) {
                androidx.compose.ui.input.pointer.PointerButton.Back -> code.documents.navigation.goBack()
                androidx.compose.ui.input.pointer.PointerButton.Forward -> code.documents.navigation.goForward()
                else -> continue
            }
            event.changes.forEach { it.consume() }
        }
    }
}
