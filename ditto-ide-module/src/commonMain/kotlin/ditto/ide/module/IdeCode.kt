package ditto.ide.module

import ditto.ide.CodeMessage
import toolkit.text.loc
import toolkit.files.FilePath
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.TextDocument
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentPanel
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.ProjectFindState
import ditto.ide.code.CodeEditor
import toolkit.appshell.keys.chordOf
import toolkit.ui.model.UndoStack
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * The IDE's code documents in one host's [context]: every text file opened there, one [CodeDocuments] over the host's
 * workspace (the directory it works in; the person's home where it names none), its Find in Files, and each document's
 * tab ([IdeTab]), as the host's [IdeCodeHost] says where it gives one. Made once for a context ([of]) and closed with it.
 */
class IdeCode private constructor(private val context: DocumentContext) : AutoCloseable {
    private val tabsOf = LinkedHashMap<CodeDocument, IdeTab>()

    // Code that is part of a document of another kind ([adopt]), which shows that document.
    private val adopted = HashMap<CodeDocument, EditorDocument>()

    // Asked for once it is needed, not as the code is made: the host's service may itself be what makes it.
    private val hosting: IdeCodeHost? by lazy { context.service(IdeCodeHost::class) }

    /** The code documents open, each in its tab. */
    val tabs: List<IdeTab> get() = tabsOf.values.toList()

    /** The directory the documents are of: paths show from it, and Find in Files searches it. */
    val root: FilePath get() = hosting?.root ?: context.workspace ?: ditto.ide.Disk.home

    // What the documents told the person last, and the notice it shows as.
    @Volatile
    private var told: Pair<CodeMessage, toolkit.ui.Notice>? = null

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
        override val root: FilePath get() = this@IdeCode.root
        // A file's module comes from its build (Gradle); else, in a directory, its sources (`src`, or the directory itself),
        // else the directory the file is in.
        override val sourceDirectory: FilePath? get() = hosting?.sourceDirectory ?: context.workspace?.let(IdeDirectory::sourceDirectoryOf)
        override val log: CodeLog get() = this@IdeCode.log
        override fun show(document: CodeDocument) = context.show(documentOf(document))
        override fun keptFromView(file: FilePath): String? = hosting?.keptFromView(file)
        override val projectFind: ProjectFindState get() = this@IdeCode.projectFind
        override fun missing(document: CodeDocument) {
            hosting?.missing(document)
        }
        override fun kept(document: CodeDocument) = context.keep(document.file)
        override fun tell(message: CodeMessage): Boolean {
            val notice = toolkit.ui.Notice(message.text, message.about, message.tone, message.goes)
            told = message to notice
            return context.tell(notice, message.document?.let { adopted[it] ?: tabsOf[it] })
        }
        override fun putAway(message: CodeMessage) {
            told?.takeIf { it.first === message }?.let { context.putAway(it.second) }
        }
        // The documents' keys run from the person's keymap, as they bound them.
        override val keys = ditto.ide.DocumentKeys(context::keys) { action, chord -> context.runs(action, chord) }
    })

    /**
     * [file]'s document in its tab, opened where it is not open, its code taking the keyboard but for a preview's
     * ([previewing]); null where it is not text, or too large.
     */
    fun open(file: FilePath): EditorDocument? {
        val wanted = file
        val quiet = previewing == wanted
        if (quiet) previewing = null
        val toRead = reading == wanted
        if (toRead) reading = null
        opening = wanted
        return try {
            codeOf(wanted, takeKeys = !quiet)?.also { if (toRead) it.startsInPreview = true }?.let(::documentOf)
        } finally {
            opening = null
        }
    }

    /** The file being read into its document ([open]), off the interface's thread where the host reads there: it has no tab yet. */
    @Volatile
    internal var opening: FilePath? = null
        private set

    /**
     * A new document, never saved, in its tab: "Untitled-1", the next number free among those open, offered first to
     * Save as in the workspace, else the person's documents directory.
     */
    fun untitled(): EditorDocument = untitled(ditto.ide.DecodedText("", ditto.ide.TextEncoding.UTF_8))

    /**
     * Work a crash left unsaved, [bytes] as its copy held it, as a document never saved, in its tab: named as [file], the
     * file it was of, where Save as offers it first, so what the file holds now is written over only as the person
     * says; as a new one where it was no file's.
     */
    fun recovered(bytes: ByteArray, file: FilePath?): EditorDocument {
        val read = requireNotNull(CodeDocuments.decode(bytes)) { "it is not text" }
        return if (file == null) untitled(read) else tabOf(documents.untitled(file.name, file, read).also { it.takeKeyboard() })
    }

    private fun untitled(read: ditto.ide.DecodedText): EditorDocument {
        val taken = documents.documents.filter { it.untitled }.map { it.name }.toSet()
        val name = generateSequence(1) { it + 1 }.map { "Untitled-$it" }.first { it !in taken }
        val directory = context.workspace ?: documentsDirectory()
        // Its text takes the keyboard as it shows, so what is typed next goes in it.
        return tabOf(documents.untitled(name, directory.resolve(name), read).also { it.takeKeyboard() })
    }

    /** The document [document] shows in: the one it is the code of ([adopt]), else its tab. */
    fun documentOf(document: CodeDocument): EditorDocument = adopted[document] ?: tabOf(document)

    /** [file]'s code document, opened, or the one open, as the host says it opens ([IdeCodeHost.opening], [IdeCodeHost.readOnly]). */
    private fun codeOf(file: FilePath, takeKeys: Boolean = true): CodeDocument? {
        val wanted = file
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
    fun adopt(path: String, text: String, saved: String, file: FilePath, encoding: ditto.ide.TextEncoding, store: ditto.ide.TextStore, tab: EditorDocument): CodeDocument {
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
    private var previewing: FilePath? = null

    /** The file a preview asked to be read ([preview] with `read`), which opens showing its preview view whole. */
    @Volatile
    private var reading: FilePath? = null

    /**
     * Opens [file] in the host's preview tab, the keyboard staying where it is, as a click on it in the files does; where
     * [read], as a README opened for the person (not by them), showing its preview whole (Markdown rendered) where its
     * language has one.
     */
    fun preview(file: FilePath, read: Boolean = false) {
        val opening = tabs.none { it.file == file }
        previewing = file.takeIf { opening }
        reading = file.takeIf { opening && read }
        context.preview(file)
    }

    /** [document]'s tab, made the first time it is asked for. */
    fun tabOf(document: CodeDocument): IdeTab = tabsOf.getOrPut(document) { hosting?.tab(this, document) ?: IdeTab(this, document) }

    /** Another tab showing [document]'s file, sharing its text, undo and saved state with its own caret and scroll. */
    fun anotherView(document: CodeDocument): EditorDocument = tabOf(documents.anotherView(document))

    /** Writes [contents] to [file] through the host's files, off the interface's thread. */
    internal suspend fun write(file: FilePath, contents: ditto.ide.CodeContents) =
        withContext(ditto.ide.ioDispatcher) { context.files.write(file, contents.bytes()) }

    internal fun closed(tab: IdeTab) {
        tabsOf.remove(tab.document)
    }

    override fun close() = documents.close()

    companion object {
        /** Whether the program's own menu offers Find in files, as the standalone IDE's does. */
        var findInMenu: Boolean = false

        /** The code documents of [context], made the first time they are asked for. */
        fun of(context: DocumentContext): IdeCode = context.shared(IdeCode::class) { IdeCode(context) }
    }
}

/** A text file open in a host, as one of its documents: the IDE's code document, in its tab; a host's own kind of tab is one ([IdeCodeHost.tab]). */
open class IdeTab(private val code: IdeCode, val document: CodeDocument) : TextDocument {
    override val file: FilePath get() = document.file

    /** Where it was never saved, or its file is gone: Save asks where then, that file first, and nothing else writes it. */
    override val untitled: Boolean get() = document.asksWhere
    override val title: String get() = if (document.missing) "{file} (missing)".loc("file" to document.name) else document.name
    override val tip: String get() = if (document.missing) "{file} was deleted or moved".loc("file" to document.path) else document.path
    override val icon: ImageVector? get() = ditto.ide.FileMark.of(document.file, document.editor.language).icon
    override val dirty: Boolean get() = document.dirty
    override val undo: UndoStack get() = document.undo
    override val text: String get() = document.text
    override val savedText: String get() = document.saved
    override val hasErrors: Boolean get() = document.hasErrors
    override val caret: Int get() = document.editor.buffer.offsetOf(document.editor.primary.caret)

    /** Through where jumps left the caret, in the files still open ([ditto.ide.Navigation]). */
    override val backForward: toolkit.ui.BackForward get() = code.documents.navigation

    /** Another view of this file for split view: same text, undo, dirty mark and file; own caret, selection and scroll. */
    override val anotherView: (() -> EditorDocument)? get() = { code.anotherView(document) }

    override fun takeKeyboard() = document.takeKeyboard()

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
            listOf(CodeEditor.Replacement(buffer.placeOf(from), buffer.placeOf(to), replacement)),
            listOf(ditto.ide.code.Selection(after, after)),
        )
        if (typed) editor.reveal(centre = true)
        return typed
    }

    /** The tab's keys, as every host of the code editors has them ([ditto.ide.IdeKeys.actionsOf]), heard while its text has the keyboard. */
    override val keyActions: List<toolkit.appshell.keys.KeyAction> get() =
        // Quick search lists the menu's entries and these alike, so what the menu has is not here again. Its key reaches the text all the same.
        if (IdeCode.findInMenu) document.keyActions.filter { it.id != CodeEditor.FIND_IN_FILES } else document.keyActions

    /** Find in files, of the whole project, from wherever the keyboard is beside its text: its table, its preview, the files. */
    override fun keyLeft(event: KeyEvent): Boolean {
        val chord = chordOf(event)?.takeIf { event.type == KeyEventType.KeyDown } ?: return false
        if (code.documents.host.keys?.runsCode(CodeEditor.FIND_IN_FILES, chord) != true) return false
        val find = document.commands.findInFiles ?: return false
        find()
        return true
    }

    /** A document with a file writes it itself, as Save and closing its tab ask; whether its file then holds it all. */
    override suspend fun saveAndWait(): com.isycat.editormodule.extension.SaveOutcome = try {
        // Its text as it stood was written: what is typed meanwhile is the next save's.
        if (!code.documents.saveAndWait(document)) notSaved()
        else com.isycat.editormodule.extension.SaveOutcome.Saved
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        com.isycat.editormodule.extension.SaveOutcome.NotSaved(failure.message ?: failure::class.simpleName ?: "its save failed".loc)
    }

    /** Save as of one with a file: that file stays as it is, and the tab is [file]'s from then on. One kept in a store, or only read, stays its own. */
    override suspend fun saveAndWait(file: FilePath): com.isycat.editormodule.extension.SaveOutcome {
        if (document.store != null || document.readOnly) return super.saveAndWait(file)
        return try {
            code.documents.saveAs(document, file) { contents -> code.write(file, contents) }
            com.isycat.editormodule.extension.SaveOutcome.Saved
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            com.isycat.editormodule.extension.SaveOutcome.NotSaved(failure.message ?: failure::class.simpleName ?: "its save failed".loc)
        }
    }

    private fun notSaved() = com.isycat.editormodule.extension.SaveOutcome.NotSaved(
        document.notSaved ?: "{file} still has changes its file does not hold".loc("file" to title),
    )

    /** Saving by itself writes the text as typed, never formatted under the caret. */
    override suspend fun saveByItself(): com.isycat.editormodule.extension.SaveOutcome = try {
        if (!code.documents.autoSaveAndWait(document)) notSaved()
        else com.isycat.editormodule.extension.SaveOutcome.Saved
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        com.isycat.editormodule.extension.SaveOutcome.NotSaved(failure.message ?: failure::class.simpleName ?: "its save failed".loc)
    }

    /** One never saved, or whose file is gone, is written where Save as asks, and is that file's from then on; one with a file saves itself. */
    override fun snapshot(): com.isycat.editormodule.extension.DocumentSnapshot? {
        if (!document.asksWhere) return null
        val contents = document.contents()
        return CodeSnapshot(contents) { file -> code.documents.savedAs(document, file, contents.text) }
    }

    /** Its text as typed, whether or not it has a file: what a crash would lose of it. */
    override fun crashCopy(): com.isycat.editormodule.extension.DocumentSnapshot? = CodeSnapshot(document.contents()) {}

    @Composable
    override fun Content(modifier: Modifier) = CodeDocumentPanel(code.documents, document, modifier)

    override fun close() {
        document.close()
        code.closed(this)
    }
}

/** Code as it stood ([contents]), written as its file is: in its line ends and encoding. */
private class CodeSnapshot(private val contents: ditto.ide.CodeContents, private val saved: (FilePath) -> Unit) : com.isycat.editormodule.extension.DocumentSnapshot {
    override suspend fun write(files: toolkit.files.FileStore, file: FilePath) = files.write(file, contents.bytes())

    override fun savedAs(file: FilePath) = saved(file)
}
