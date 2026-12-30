package ditto.ide

import com.isycat.compose.ditto.Tone
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import toolkit.appshell.keys.chordOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import com.isycat.editormodule.ui.DocumentModeContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import toolkit.text.loc
import toolkit.ui.model.UndoStack
import toolkit.ui.Theme
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import toolkit.ui.AutoSave
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.CodeThemes
import ditto.ide.code.CodeView
import ditto.ide.code.EditKind
import ditto.ide.code.altGraph
import ditto.ide.code.FileLanguages
import ditto.ide.code.Language
import ditto.ide.code.CodeFormat
import toolkit.files.FilePath
import toolkit.files.shown
import kotlinx.coroutines.isActive

/**
 * A text file open in the code editor, in its language: saved straight to its file, or, where it has a [store], through
 * that, as a host program may keep a document's unsaved text apart from its file.
 */
class CodeDocument internal constructor(
    private val documents: CodeDocuments,
    internal val shared: Shared,
    language: Language,
) {
    /**
     * What every view of the same open file shares: its text, undo history, saved state, file identity and dirty tracking.
     * Released once the last view closes ([close]).
     */
    internal class Shared(
        path: String,
        val buffer: ditto.ide.code.TextBuffer,
        savedOverride: String?,
        file: FilePath,
        encoding: TextEncoding,
        val store: TextStore? = null,
        val readOnly: Boolean = false,
    ) : AutoCloseable {
        val undo = UndoStack()
        val views = mutableStateListOf<CodeDocument>()
        val marks = SharedMarks()
        val kotlinAnalysed: Long by lazy { ditto.ide.code.kotlin.KotlinFollow.newDocument() }
        var kotlinLines: List<IntArray?>? by mutableStateOf(null)
        var kotlinLinesRevision: Long by mutableStateOf(-1L)
        var hasErrors by mutableStateOf(false)
        var encoding: TextEncoding = encoding
        var path by mutableStateOf(path)
        var file: FilePath by mutableStateOf(file)
        var untitled by mutableStateOf(false)
        var missing by mutableStateOf(false)
        var notSaved: String? = null
        var saidNotSaved = false
        var toldNotSaved: CodeMessage? = null
        var languageChosen by mutableStateOf(FileLanguages.shared.chosen(this.file) != null)
        var savedText: SavedText by mutableStateOf(if (savedOverride == null) SavedText(buffer.snapshot(), buffer.length) else SavedText.of(savedOverride))

        private var saving = false
        private var savingFrom = Int.MAX_VALUE
        private var savingTo = -1
        private var saves = 0
        private var lastSave = 0

        private var dirtyRevision = if (savedOverride == null) buffer.revision else -1L
        private var dirtySaved: SavedText? = if (savedOverride == null) savedText else null
        private var dirtyNow = false
        private var sameAtLines = savedOverride == null
        private var changedFrom = Int.MAX_VALUE
        private var changedTo = -1

        private val bufferSubscription = buffer.listen { change ->
            marks.problems.edited(change)
            marks.hints.edited(change)
            // A declaration whose name went with the edit goes with it.
            marks.visions.edited(change) { _, _, target -> change.removedLength > 0 && change.start < target && change.oldEnd > target }
            if (sameAtLines) {
                changedTo = widened(changedTo, change)
                changedFrom = minOf(changedFrom, change.start.line)
            }
            if (saving) {
                savingTo = widened(savingTo, change)
                savingFrom = minOf(savingFrom, change.start.line)
            }
        }

        private fun widened(to: Int, change: ditto.ide.code.TextChange): Int =
            maxOf(change.newEnd.line, if (to > change.oldEnd.line) to + change.lineDelta else change.newEnd.line)

        fun beginSave(): Int {
            saving = true
            savingFrom = Int.MAX_VALUE
            savingTo = -1
            return ++saves
        }

        fun savedAs(text: SavedText, save: Int) {
            if (save < lastSave) return
            lastSave = save
            savedText = text
            if (!saving || save != saves) return
            saving = false
            sameAtLines = true
            changedFrom = savingFrom
            changedTo = savingTo
            dirtySaved = text
            dirtyRevision = -1
        }

        fun isDirty(revision: Long): Boolean {
            val saved = savedText
            if (revision != dirtyRevision || saved !== dirtySaved) {
                dirtyNow = when {
                    buffer.length != saved.length || buffer.lineCount != saved.lines.size -> true
                    saved !== dirtySaved || !sameAtLines -> !buffer.contentEquals(saved.lines)
                    changedFrom > changedTo -> false
                    // The same number of lines, those around the changed ones the same: only the changed ones can differ.
                    else -> !buffer.linesMatch(changedFrom, changedTo, saved.lines)
                }
                if (!dirtyNow) {
                    // The same again: what changes from here on is all that can differ.
                    sameAtLines = true
                    changedFrom = Int.MAX_VALUE
                    changedTo = -1
                } else if (saved !== dirtySaved) sameAtLines = false
                dirtyRevision = revision
                dirtySaved = saved
            }
            return dirtyNow
        }

        override fun close() = bufferSubscription.close()
    }

    internal constructor(
        documents: CodeDocuments,
        path: String,
        text: String,
        saved: String,
        file: FilePath,
        encoding: TextEncoding,
        store: TextStore? = null,
        readOnly: Boolean = false,
    ) : this(
        documents,
        Shared(path, ditto.ide.code.TextBuffer(text), if (text === saved) null else saved, file, encoding, store, readOnly),
        FileLanguages.shared.also { it.refresh() }.languageOf(file),
    )

    internal constructor(
        documents: CodeDocuments,
        path: String,
        buffer: ditto.ide.code.TextBuffer,
        file: FilePath,
        encoding: TextEncoding,
        store: TextStore? = null,
        readOnly: Boolean = false,
    ) : this(
        documents,
        Shared(path, buffer, null, file, encoding, store, readOnly),
        FileLanguages.shared.also { it.refresh() }.languageOf(file),
    )

    /** Where its text is kept other than its file alone; null for a plain file. */
    val store: TextStore? get() = shared.store

    /** Whether it is read and not edited, as a library's source is. */
    val readOnly: Boolean get() = shared.readOnly

    /** What its menu and keys can do that its views know (go to definition, rename), set by the panel showing it. */
    var commands: CodeCommands = CodeCommands()

    /** Whether its text, as its analysis last checked it, has errors: false until one has, and for a language with none. */
    var hasErrors: Boolean
        get() = shared.hasErrors
        set(value) { shared.hasErrors = value }

    /** Its analysis while a panel shows it; null while none does, and for a language with none. */
    internal var analysis by mutableStateOf<DocumentAnalysis?>(null)

    /** Whether Alt is held over its text, read from the keys that reach it: a selection bar then shows its buttons' keys. */
    var altHeld by mutableStateOf(false)

    /** Its keys, as every host runs and lists them ([IdeKeys.actionsOf]), made once its language is known. */
    val keyActions: List<toolkit.appshell.keys.KeyAction> by lazy { IdeKeys.actionsOf(this) }

    /** How its file is written, which its text is saved in again: UTF-8 with or without a byte-order mark, or others. */
    var encoding: TextEncoding
        get() = shared.encoding
        internal set(value) { shared.encoding = value }

    /** Where it lies, as shown: an asset's path, or a file's path from the host's directory. */
    var path: String
        get() = shared.path
        internal set(value) { shared.path = value }

    var file: FilePath
        get() = shared.file
        internal set(value) { shared.file = value }

    /**
     * Whether it was never saved, as New makes one: [file] is where Save as offers it first, and nothing writes there
     * until the person chooses where ([CodeDocuments.savedAs]).
     */
    var untitled: Boolean
        get() = shared.untitled
        internal set(value) { shared.untitled = value }

    /**
     * Whether its file is gone, deleted, renamed or moved by another program, its text open here alone: nothing writes the
     * file back until the person says so, as its host's Save as asks ([CodeDocuments.savedAs]). False again once a file is
     * there ([CodeHost.missing] is told of both).
     */
    var missing: Boolean
        get() = shared.missing
        internal set(value) { shared.missing = value }

    /**
     * Why its last save wrote nothing, as the person reads it; null where it wrote. For whoever asked for that save and
     * waited ([CodeDocuments.saveAndWait], [CodeDocuments.autoSaveAndWait]) to say; the documents tell it for any other.
     */
    var notSaved: String?
        get() = shared.notSaved
        internal set(value) { shared.notSaved = value }

    /** Whether [notSaved] was said, by the documents or to whoever asked for the save. */
    internal var saidNotSaved: Boolean
        get() = shared.saidNotSaved
        set(value) { shared.saidNotSaved = value }

    /** What the documents told of its failed save, or of its file that went, while that is so. */
    internal var toldNotSaved: CodeMessage?
        get() = shared.toldNotSaved
        set(value) { shared.toldNotSaved = value }

    /** Whether Save asks where, as its host's Save as does: it was never saved, or its file is gone ([missing]). */
    val asksWhere: Boolean get() = untitled || missing && !readOnly

    val editor = CodeEditor(shared.buffer, language, shared.readOnly, shared.undo)

    init {
        shared.views += this
        editor.file = { this.file.takeUnless { untitled } }
        editor.onChange = { documents.changed(this) }
    }

    /**
     * Its text as it stands is about to be written: the lines changed from now on are what can differ from it once
     * [savedAs] says it was. Returns the save's number, which [savedAs] is given.
     */
    internal fun beginSave(): Int = shared.beginSave()

    /**
     * Its file now holds [text], its text as it stood at [beginSave]: that is what is saved, and the unsaved mark compares
     * only the lines changed since, never the whole text again.
     */
    internal fun savedAs(text: SavedText, save: Int) = shared.savedAs(text, save)

    /** Whether its language was set by hand ([FileLanguages]), not found from its name. */
    var languageChosen: Boolean
        get() = shared.languageChosen
        private set(value) { shared.languageChosen = value }

    /**
     * Reads it in [language] from now on, and opens it so again; null for the language it is detected in. For [everyFile],
     * every file with its extension is read so (this one included, its own choice dropped), open or not; null sets them
     * back to the language their name says.
     */
    fun chooseLanguage(language: Language?, everyFile: Boolean = false) {
        val languages = FileLanguages.shared
        val extension = FileLanguages.extensionOf(file.name)
        if (everyFile && extension != null) {
            languages.choose(file, null)
            languages.associate(extension, language)
            documents.languagesChanged()
        } else {
            languages.choose(file, language)
        }
        relanguage()
    }

    /** Whether this is the only open view of its underlying document. */
    internal val isOnlyView: Boolean get() = shared.views.size <= 1

    /** Whether this view leads file-wide background analysis and checks shared across split views of the same file. */
    internal val isPrimaryView: Boolean get() = shared.views.firstOrNull() === this

    /** Reads it again in the language [FileLanguages] gives it, as one chosen for its whole extension changes. */
    internal fun relanguage() {
        languageChosen = FileLanguages.shared.chosen(file) != null
        val language = FileLanguages.shared.languageOf(file)
        if (editor.language !== language) {
            hasErrors = false
            shared.marks.clear()
            shared.kotlinLines = null
            shared.kotlinLinesRevision = -1L
        }
        for (view in shared.views) view.editor.language = language
    }

    /**
     * How it can show besides its source, as its language's module has it (Markdown live or rendered, a CSV file as a
     * table), and what shows now; null where it shows only its source. Made again as its language changes.
     */
    val modes: com.isycat.editormodule.ui.DocumentModes?
        get() {
            val language = editor.language
            if (language !== modesLanguage) {
                modesLanguage = language
                madeModes = LanguageModule.of(language)?.modes(this)?.also { made ->
                    if (startsInPreview) made.preview?.let { made.choose(com.isycat.editormodule.ui.DocumentMode.View(it)) }
                }
            }
            return madeModes
        }

    /**
     * Whether its [modes] start in their preview view, where they have one (a README opened for the person, to be read):
     * said before they are made, where they are first read, so the choice is made in the snapshot that makes them.
     */
    var startsInPreview: Boolean = false
    private var modesLanguage: Language? = null
    private var madeModes: com.isycat.editormodule.ui.DocumentModes? = null

    /** What [key]'s module keeps for it, made the first time it is asked for; closed with it where it is [AutoCloseable]. */
    fun <T> data(key: DocumentData<T>): T {
        if (key in kept) @Suppress("UNCHECKED_CAST") return kept[key] as T
        return key.make(this).also { kept[key] = it }
    }
    private val kept = HashMap<DocumentData<*>, Any?>()

    /** Lets the module of its file's own language read it ahead, as it opens on the thread the host opens files on, so its first frame need not. */
    fun prepare() {
        LanguageModule.of(Language.forFile(file.name))?.prepare(this)
    }

    /** What its file holds, as lines: those of its text as it was read or written, shared with its text where they are still the same. */
    internal var savedText: SavedText
        get() = shared.savedText
        set(value) { shared.savedText = value }

    /** What its file holds, joined: made each time it is asked for. */
    var saved: String
        get() = savedText.toString()
        internal set(value) {
            savedText = SavedText.of(value)
        }

    /** Its text as it stands is what its file holds, as it was just read or written. */
    internal fun savedNow() {
        savedText = SavedText(editor.buffer.snapshot(), editor.buffer.length)
    }

    val name: String get() = path.substringAfterLast('/')

    /**
     * Whether its text differs from what is [saved]: told by their lengths where they differ, else by comparing only the
     * lines changed since the two were last found the same, in place; the whole text is compared only where [saved]
     * itself changed. A key typed in a huge file costs nothing here.
     */
    val dirty: Boolean get() = shared.isDirty(editor.revision)

    /** Counts the times it was brought forward, so its code takes the keyboard. */
    var reveals by mutableIntStateOf(0)
        internal set

    /**
     * Whether its tab is a preview: opened by a click on a file, replaced by the next such click, and kept (false) once
     * the code is clicked in or typed in, or its entry double clicked (ux-standards W13). Scrolling does not keep it.
     */
    var preview by mutableStateOf(false)

    /** Whether the code takes the keyboard as the document comes forward; not where the file pane opened it and keeps the keys. */
    var takesKeys = true
        internal set

    /** Gives its view the keyboard where it shows, as when a panel that had it hides. */
    fun takeKeyboard() {
        takesKeys = true
        reveals++
    }

    /** Its text as it stands, as a file written as its own would hold it: taken at once, however long the text. */
    fun contents(): CodeContents = CodeContents(SavedText(editor.buffer.snapshot(), editor.buffer.length), editor.buffer.lineSeparator, encoding)

    val undo: UndoStack get() = editor.undo
    val text: String get() = editor.text

    fun save() = documents.save(this)

    /** [save] as saving by itself does it ([AutoSave]): whole, never formatted. */
    fun autoSave() = documents.autoSave(this)

    /** Lets go of it, dropping any text it has unsaved, as its tab closes. */
    fun close() {
        documents.close(this)
        kept.values.forEach { (it as? AutoCloseable)?.close() }
        editor.close()
    }
}

/**
 * Where a document's text is kept besides its file, as a host program may keep a document's unsaved text apart from its file:
 * told as the text changes, asked to save, told when the document closes.
 */
interface TextStore {
    /** [document]'s text changed: [bytes] as its file would hold it, or null where it is back to what is saved. */
    fun changed(document: CodeDocument, bytes: ByteArray?)

    /** Saves [document]'s text: whether it was written. A [DiskFailure] says why it was not ([CodeDocument.notSaved]). */
    fun save(document: CodeDocument, bytes: ByteArray): Boolean

    /** [document] closed, its unsaved text with it. */
    fun closed(document: CodeDocument)
}

/** Where the code documents say what happened: the application's console. */
interface CodeLog {
    fun info(message: String)
    fun warning(message: String)
    fun error(message: String, failure: Throwable? = null)
}

/** What the code documents need from the application that holds them. */
interface CodeHost {
    /** The directory its files are of: paths show from it, and Find in Files searches it. */
    val root: FilePath

    /** Where the Kotlin its files hold is compiled from, the module's sources; null for none. */
    val sourceDirectory: FilePath?

    val log: CodeLog

    /** Brings [document] to the front, opening its tab where it has none. */
    fun show(document: CodeDocument)

    /** Find in Files over [root], which every editor of the application shares. */
    val projectFind: ProjectFindState

    /**
     * Why the host keeps [file]'s source from view, where it does (as an engine keeps its own sensitive sources from
     * those who turned showing them off): told ([tell]) instead of opening it. Null, by default, where it opens.
     */
    fun keptFromView(file: FilePath): String? = null

    /** [document]'s file went, or one is there again, as its [CodeDocument.missing] says: told on the interface's thread. */
    fun missing(document: CodeDocument) {}

    /** [document], a preview's, was kept: its code took the keyboard by a click or a key ([CodeDocuments.focused]). */
    fun kept(document: CodeDocument) {}

    /**
     * How the host's keymap reaches its documents ([DocumentKeys]): their keys run as the person bound them, and their
     * menus and selection bar write those keys. Null for a host with no keymap, whose editors answer their own keys.
     */
    val keys: DocumentKeys? get() = null

    /**
     * Shows the person [message], in place of the one told before it: whether it is shown. By default no message is, and
     * what the documents say is in the [log], and at the caret where the person asked for something there. Called on any
     * thread, as the log is.
     */
    fun tell(message: CodeMessage): Boolean = false

    /** [message], told before, is no longer so: put away where it still shows. */
    fun putAway(message: CodeMessage) {}
}

/**
 * A document's text as it stood when [CodeDocument.contents] took it, its lines shared with the document's: joined ([text],
 * `\n` line ends) and written ([bytes]) where they are asked for, on any thread.
 */
class CodeContents internal constructor(private val taken: SavedText, private val separator: String, private val encoding: TextEncoding) {
    val text: String by lazy { taken.toString() }

    /** As its file holds it, in its line ends and encoding; in UTF-8 where that encoding cannot hold what was typed. */
    fun bytes(): ByteArray {
        val written = if (separator == "\n") text else text.replace("\n", separator)
        return (if (encoding.charset == TextCharset.UTF_8 || encoding.charset.canEncode(written)) encoding else TextEncoding.UTF_8).encode(written)
    }
}

/**
 * A text as its lines ([lines], joined by `\n`, [length] characters): what a document's file holds, kept as the lines of
 * the text it was read or written from ([ditto.ide.code.TextBuffer.snapshot]), so a huge file is not held twice.
 */
class SavedText internal constructor(val lines: List<String>, val length: Int) {
    /** Whether it is [text] (`\n` line ends). */
    fun contentEquals(text: String): Boolean {
        if (text.length != length) return false
        var at = 0
        for ((i, line) in lines.withIndex()) {
            if (i > 0 && text[at++] != '\n') return false
            if (!text.regionMatches(at, line, 0, line.length)) return false
            at += line.length
        }
        return true
    }

    override fun toString(): String = ditto.ide.code.joined(lines, length)

    companion object {
        /** [text] (`\n` line ends) as lines. */
        internal fun of(text: String): SavedText = SavedText(text.split('\n'), text.length)
    }
}

/**
 * The text files open in the code editor, for one [host]. A file with a store (as a host program may give it) keeps its unsaved text
 * there; a plain file saves to its file, refusing to write over a change another program made to it since it was read.
 * A file is saved as it was written (its character set, its byte-order mark and its line breaks), and written whole or
 * not at all; one that changes on disk while open reads its new text where nothing here is unsaved.
 */
class CodeDocuments(val host: CodeHost) : AutoCloseable {
    /** Work the documents start that outlives a panel (a save waiting for ktlint), on the interface's thread. */
    private val work = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + interfaceThread)
    val log: CodeLog get() = host.log

    private var closed = false

    init {
        LanguageServices.documentsOpened()
    }

    val documents = mutableStateListOf<CodeDocument>()

    /** The document last brought to the front or given the keyboard, where a jump starts from. */
    var front: CodeDocument? = null
        private set

    /** Where jumps left the caret, to go back and forward through. */
    val navigation = Navigation(this)

    /** Go to Symbol over the host's directory; null where no language here finds declarations. */
    val symbols: GoToSymbolState? by lazy {
        ProjectSymbols.of(host.root)?.let { source -> GoToSymbolState(source, { host.root }, { file -> openFile(file)?.editor }) { jump -> navigation.jump(jump) } }
    }

    /** File Structure (Ctrl+F12), which every code editor here shares. */
    val structure = FileStructureState()

    /** Find Usages (Alt+F7), which every code editor here shares. */
    val usages = FindUsagesState({ host.root }, { file -> openFile(file)?.editor }) { jump -> navigation.jump(jump) }

    /** [document] has the keyboard, as its code is clicked into. */
    fun focused(document: CodeDocument) {
        // The keyboard came to its code by a click or a key, not by being opened from the file pane: it is kept.
        document.preview = false
        host.kept(document)
        // Another file coming forward leaves the one before as it is: saved, where saving goes by itself.
        front?.takeIf { it.shared !== document.shared }?.let(::autoSave)
        if (front?.shared !== document.shared) buildFileShown(document)
        front = document
    }

    private fun isOpen(document: CodeDocument): Boolean = documents.any { it.shared === document.shared }

    /** Another view of [document] sharing its text, undo history, saved state and file, with its own caret, scroll and folds. */
    fun anotherView(document: CodeDocument): CodeDocument =
        CodeDocument(this, document.shared, document.editor.language)

    private fun buildFileShown(document: CodeDocument) {
        if (!document.readOnly && ditto.ide.gradle.isBuildFile(document.file.name)) ditto.ide.gradle.ProjectBuilds.buildFileShown(document.file)
    }

    /** Each document's wait for the files to be left alone, which a change starts anew. */
    private val idle = HashMap<CodeDocument.Shared, Job>()

    /**
     * Writes [document] if it has unsaved text and saving goes by itself ([AutoSave]): whole, never formatted, and
     * with undo as it was; a file another program changed meanwhile is left alone, as any save leaves it.
     */
    fun autoSave(document: CodeDocument) = autoSave(document, inBackground = false)

    /**
     * [autoSave], its file written [inBackground] where asked, as the keyboard leaves it or typing pauses: the file is
     * then written once this returns, not when.
     */
    fun autoSave(document: CodeDocument, inBackground: Boolean) {
        idle.remove(document.shared)?.cancel()
        if (AutoSave.enabled && document.dirty && !document.readOnly && isOpen(document)) write(document, inBackground, byItself = true)
    }

    /**
     * [autoSave], waited for without holding the interface's thread: written in the background, its document told, then
     * this returns whether its text as it stood was written (or needed no writing). Text typed meanwhile stays unsaved.
     * Why it was not is the caller's to say ([CodeDocument.notSaved]): the log does not.
     */
    suspend fun autoSaveAndWait(document: CodeDocument): Boolean {
        idle.remove(document.shared)?.cancel()
        if (!AutoSave.enabled || !document.dirty || document.readOnly || !isOpen(document)) return !document.dirty
        return write(document, inBackground = true, awaited = true)?.await() ?: !document.dirty
    }

    /** [autoSave] of every document open, written once it returns: before a game runs. */
    fun autoSaveAll() = documents.toList().forEach(::autoSave)

    /** [autoSave] of every document open, written in the background: as the window loses the keyboard. */
    fun autoSaveAllSoon() = documents.toList().forEach { autoSave(it, inBackground = true) }

    /** Starts [document]'s wait anew after a change, at the end of which it is saved. */
    private fun scheduleAutoSave(document: CodeDocument) {
        idle.remove(document.shared)?.cancel()
        if (!AutoSave.enabled || !document.dirty || document.readOnly || document.asksWhere) return
        idle[document.shared] = work.launch {
            AutoSave.wait(AutoSave.idleSeconds * 1000L)
            idle.remove(document.shared)
            document.shared.views.firstOrNull()?.let { autoSave(it, inBackground = true) }
        }
    }

    /**
     * A document whose text [store] keeps, open with [text] (its unsaved text, or what is saved), [saved] what its file
     * holds: shown as [path], read as [file] for its language and its directory.
     */
    fun adopt(path: String, text: String, saved: String, file: FilePath, encoding: TextEncoding, store: TextStore): CodeDocument =
        CodeDocument(this, path, text, saved, file, encoding, store).also { opened ->
            documents += opened
        }

    /** Every open document read again in its language, as the language of a whole extension was chosen. */
    internal fun languagesChanged() = documents.forEach(CodeDocument::relanguage)

    /**
     * A new document, never saved ([CodeDocument.untitled]), shown as [name]: empty, or holding [read], work a crash left
     * in no file; read in the language [file]'s name says, [file] where Save as offers it first.
     */
    fun untitled(name: String, file: FilePath, read: DecodedText = DecodedText("", TextEncoding.UTF_8)): CodeDocument =
        CodeDocument(this, name, read.text, if (read.text.isEmpty()) read.text else "", file, read.encoding).also { made ->
            made.untitled = true
            documents += made
        }

    /**
     * [document], never saved or its file gone ([CodeDocument.asksWhere]), was written to [file] holding [text]: [file]'s from now on, read in the language its name
     * says, what was written saved and an edit made meanwhile still unsaved.
     */
    fun savedAs(document: CodeDocument, file: FilePath, text: String) {
        moved(document, shownPath(file), file)
        document.untitled = false
        found(document)
        document.saved = lines(text)
        watched[document.shared] = Stamp.of(file)
        document.relanguage()
    }

    /**
     * Save as: [document]'s text as it stands is written by [write], to [file], which is its file from then on ([savedAs]).
     * The file it was keeps what it held. A failure of [write] leaves the document as it was.
     */
    suspend fun saveAs(document: CodeDocument, file: FilePath, write: suspend (CodeContents) -> Unit) {
        val contents = document.contents()
        write(contents)
        // A save to the file it was, begun before or meanwhile, ends first: it says what that file holds, not this one.
        underWay[document.shared]?.ended?.await()
        savedAs(document, file, contents.text)
        document.notSaved = null
        putAwayNotSaved(document)
    }

    /** [file] as a document shows it: from the project's root where it is in it. */
    private fun shownPath(file: FilePath): String = if (file.startsWith(host.root)) file.relativeTo(host.root) else displayPath(file)

    /**
     * [document]'s file was renamed [file] (a refactoring renamed it, [MovedFile]): the document is [file]'s from now on,
     * its unsaved text kept, read in the language [file]'s name says.
     */
    internal fun renamedTo(document: CodeDocument, file: FilePath) {
        val language = document.file.extension != file.extension || Language.forFile(document.file.name) != Language.forFile(file.name)
        moved(document, shownPath(file), file)
        watched.updateIfPresent(document.shared) { Stamp.of(file) }
        if (language) document.relanguage()
    }

    /** [document] moved: shown as [path] from now on, its file [file]. */
    fun moved(document: CodeDocument, path: String, file: FilePath) {
        if (document.file != file) found(document)
        document.path = path
        document.file = file
    }

    /**
     * [document]'s file now holds [read], as another program or a store changed it: the document reads it, unless it has
     * unsaved text of its own, which stays.
     */
    fun reread(document: CodeDocument, read: DecodedText) {
        val clean = lines(read.text)
        if (document.savedText.contentEquals(clean)) return
        val keep = document.dirty && !document.editor.buffer.contentEquals(clean)
        document.encoding = read.encoding
        document.saved = clean
        if (!keep) document.editor.setText(read.text, EditKind.RELOAD)
    }

    /** [document]'s file now holds [text], as its host wrote it: that is what is saved, its text as typed kept. */
    fun wrote(document: CodeDocument, text: String) {
        document.saved = lines(text)
    }

    /** [document]'s store put [text] in its place, saved where [isSaved]. */
    fun restored(document: CodeDocument, text: String, isSaved: Boolean) {
        if (lines(text) != document.text) document.editor.setText(text, EditKind.RELOAD)
        if (isSaved) document.savedNow()
    }

    /**
     * [file]'s document, opened and shown in front, or the one open; null where it is not text, or too large. Opened
     * [readOnly], it is read and not edited: a library's source always is, however it is opened, and so is a source a
     * program gives from its memory ([GivenSources]). A file the host keeps from view ([CodeHost.keptFromView]) does not
     * open.
     */
    fun openFile(file: FilePath, readOnly: Boolean = LanguageServices.isLibrarySource(file), takeKeys: Boolean = true): CodeDocument? {
        val wanted = file
        OpenTrail.step("open requested", wanted.name)
        val document = front?.takeIf { it.file == wanted } ?: documents.firstOrNull { it.file == wanted } ?: run {
            host.keptFromView(wanted)?.let { why ->
                tell(why, Tone.Quiet)
                return null
            }
            tooLarge(wanted)?.let {
                tell("${wanted.name} is $it, so the code editor does not open it", Tone.Failed)
                return null
            }
            val stamp = Stamp.of(wanted)
            val read = decodeStream(wanted) ?: return null
            OpenTrail.step("read and decoded (${read.buffer.length} characters)", wanted.name)
            val root = host.root
            val given = GivenSources.isPlace(wanted)
            val path = if (given) GivenSources.shownName(wanted) else if (wanted.startsWith(root)) wanted.relativeTo(root) else displayPath(wanted)
            // Its text as read is what is saved: the lines of one are those of the other, `\r\n` or not.
            CodeDocument(this, path, read.buffer, wanted, read.encoding, readOnly = readOnly || given).also {
                it.prepare()
                documents += it
                watched[it.shared] = stamp
                buildFileShown(it)
            }
        }
        OpenTrail.step("document made", wanted.name)
        show(document, takeKeys)
        OpenTrail.step("shown", wanted.name)
        return document
    }

    /**
     * Changes the file at [file] to what [change] makes of its text (`\n` line ends), named [title], without bringing
     * it to the front: in its editor where it is open, one step of its history; on disk in its own encoding and line
     * ends where it is not, an edit to undo with what made it ([toolkit.ui.model.SharedStep]). What was changed, or
     * null where [change] made nothing, the file is read only or could not be read or written.
     */
    fun change(file: FilePath, title: String, change: (String) -> String?): FileChange? {
        val wanted = file
        documents.firstOrNull { it.file == wanted }?.let { open ->
            if (open.readOnly) return null
            val next = change(open.text)?.takeIf { it != open.text } ?: return null
            val before = open.editor.undo.nextUndo
            open.editor.setText(next, title, title)
            // Its own step, never one it was folded into.
            return open.editor.undo.nextUndo?.takeIf { it !== before }?.let { FileChange(open.name, open.editor.undo, it) }
        }
        val bytes = Disk.bytes(wanted) ?: return null
        val read = decode(bytes) ?: return null
        val lineEnd = when {
            "\r\n" in read.text -> "\r\n"
            '\r' in read.text -> "\r"
            else -> "\n"
        }
        val text = read.text.replace("\r\n", "\n").replace('\r', '\n')
        val next = change(text)?.takeIf { it != text } ?: return null
        val written = WrittenFile.write(this, wanted, bytes, read.encoding, if (lineEnd == "\n") next else next.replace("\n", lineEnd), title) ?: return null
        return FileChange(wanted.name, null, written)
    }

    /** A file [change]d: its [document]'s name, the [history] it is a step of where it is open (null where it was written on disk), and the [edit]. */
    class FileChange(val document: String, val history: toolkit.ui.model.UndoStack?, val edit: toolkit.ui.model.Edit)

    /** Brings [document] to the front, its code taking the keyboard unless [takeKeys] is false: a jump, kept where it moved from another file. */
    fun show(document: CodeDocument, takeKeys: Boolean = true) = navigation.jump {
        host.show(document)
        document.takesKeys = takeKeys
        front = document
        document.reveals++
    }

    /** Where the Kotlin the files hold is compiled from. */
    val sourceDirectory: FilePath? get() = host.sourceDirectory

    /** Every file open here, with its text as it stands, unsaved edits included (skipping giant files past ProjectFind's limit). */
    fun openTexts(): Map<FilePath, String> = documents.filter { it.editor.buffer.length <= ditto.ide.code.ProjectFind.MAX_BYTES }.associate { it.file to it.editor.text }

    /** Find in Files over the host's directory. */
    val projectFind: ProjectFindState get() = host.projectFind

    /** What [key]'s module keeps for these documents (a project's index), made the first time it is asked for; closed with them where it is [AutoCloseable]. */
    fun <T : Any> data(key: DocumentsData<T>): T {
        @Suppress("UNCHECKED_CAST")
        return kept.getOrPut(key) { key.make(this) } as T
    }
    private val kept = ditto.ide.code.LockedMap<DocumentsData<*>, Any>()

    /** The text of the document open on [file], as it stands here; null where none is open. */
    fun openText(file: FilePath): String? = documents.firstOrNull { it.file == file }?.editor?.text

    internal fun changed(document: CodeDocument) {
        scheduleAutoSave(document)
        val store = document.store ?: return
        store.changed(document, if (!document.dirty) null else bytesOf(document))
    }

    /**
     * [document]'s text as its file will hold it, in its file's encoding; in UTF-8 from now on where that encoding cannot
     * hold what was typed (a file read as ISO 8859-1 given a `€`), rather than write those characters as `?`.
     */
    private fun bytesOf(document: CodeDocument): ByteArray {
        val text = document.editor.buffer.saved
        val encoding = document.encoding
        if (encoding.charset != TextCharset.UTF_8 && !encoding.charset.canEncode(text)) {
            tellOf(document, Tone.Warning) { file -> "$file now holds characters ${encoding.label} cannot, so it is saved as UTF-8" }
            document.encoding = TextEncoding.UTF_8
        }
        return document.encoding.encode(text)
    }

    /**
     * Writes [document]'s text to its file, as the file was written; every other unsaved edit stays so. Its language's
     * formatter lays it out first where Preferences ▸ Code says so, as one step that undoes on its own (here, waiting
     * for it, as closing and saving everything need the file written when this returns).
     */
    fun save(document: CodeDocument) = save(document, awaited = false)

    private fun save(document: CodeDocument, awaited: Boolean) {
        if (!document.dirty || document.asksWhere) return
        formatterOnSave(document)?.let { formatter ->
            val text = document.editor.text
            formatter.format(text, document.file, document.editor.indent)
                .onSuccess { applyFormatted(document, text, it, CodeFormat.edits(text, it)) }
                .onFailure { tell("${document.name} was saved as it stands, not formatted: ${formatter.reason(it)}", Tone.Warning, document) }
        }
        write(document, awaited = awaited)
    }

    /**
     * [save] from the document's own panel (Ctrl+S, its save button): formatted off the interface's thread, so it does
     * not wait (ktlint takes about half a second over a file it rewrites), then written. The work is the documents'
     * own, so it finishes when the panel goes (another tab brought forward meanwhile).
     */
    fun saveSoon(document: CodeDocument): kotlinx.coroutines.Deferred<Boolean>? = saveSoon(document, awaited = false)

    /**
     * [saveSoon], waited for without holding the interface's thread: whether its text as it stood was written (or needed
     * no writing). Why it was not is the caller's to say ([CodeDocument.notSaved]): the log does not.
     */
    suspend fun saveAndWait(document: CodeDocument): Boolean = saveSoon(document, awaited = true)?.await() ?: !document.dirty

    private fun saveSoon(document: CodeDocument, awaited: Boolean): kotlinx.coroutines.Deferred<Boolean>? {
        if (!document.dirty || document.asksWhere) return null
        val formatter = formatterOnSave(document) ?: return write(document, inBackground = true, awaited = awaited)
        val text = document.editor.text
        val revision = document.editor.revision
        return work.async {
            val formatted = formatter.formatOffThread(text, document.file, document.editor.indent)
            // Text typed meanwhile is formatted with the rest, as a save made now would.
            if (document.editor.revision != revision) return@async save(document, awaited).let { !document.dirty }
            formatted
                .onSuccess { (after, edits) -> applyFormatted(document, text, after, edits) }
                .onFailure { tell("${document.name} was saved as it stands, not formatted: ${formatter.reason(it)}", Tone.Warning, document) }
            write(document, inBackground = true, awaited = awaited)?.await() ?: !document.dirty
        }
    }

    private fun formatterOnSave(document: CodeDocument) = if (CodeFormat.onSave(document.editor.language)) CodeFormat.formatterFor(document.editor.language) else null

    /**
     * Writes [document]'s text to its file, as the file was written: its lines taken here, then joined, encoded, checked
     * against the file and written [inBackground] where asked, as saving by itself is, so a huge file's save does not
     * hold the interface; a text typed meanwhile stays unsaved. One kept by a [TextStore] is written here, as its store
     * asks. Writes of one document end in the order they began. Why one wrote nothing is said once: by whoever [awaited] it,
     * else by the documents ([failed]).
     */
    private fun write(document: CodeDocument, inBackground: Boolean = false, awaited: Boolean = false, byItself: Boolean = false): kotlinx.coroutines.Deferred<Boolean>? {
        // One never saved, or whose file is gone, is written where the person chooses, as its host's Save as asks.
        if (!document.dirty || document.asksWhere) return null
        if (document.store != null) return writeToStore(document, awaited, byItself).let { null }
        val buffer = document.editor.buffer
        val lines = buffer.snapshot()
        val length = buffer.length
        val separator = buffer.lineSeparator
        val encoding = document.encoding
        val saved = document.savedText
        val file = document.file
        val revision = document.editor.revision
        // Asked twice of one text, as the keyboard leaves its tab and the tab goes: the write under way is the one.
        val shared = document.shared
        if (inBackground) underWay[shared]?.let { if (it.of(revision, file, encoding, separator)) return it.ended.also { _ -> if (awaited) it.asked.awaited = true } }
        val asked = Asked(awaited)
        val save = document.beginSave()
        // Behind a write of it not yet ended, the file will hold what that one writes, not what is saved now.
        val behind = (writing[shared] ?: 0) > 0
        writing.merge(shared, 1, Int::plus)
        fun written(result: Written) {
            if (writing.merge(shared, -1, Int::plus) <= 0) {
                writing.remove(shared)
                onDisk.remove(shared)
                underWay.remove(shared)
            }
            when (result) {
                is Written.ChangedOnDisk -> failed(document, "it changed on disk since it was opened".loc, asked.awaited, byItself) {
                    tellOf(document, Tone.Warning) { file -> "$file changed on disk since it was opened, so it was not saved over; reopen it to see the change" }
                }
                is Written.Missing -> wentMissing(document, file, say = !asked.awaited)
                is Written.Failed -> failed(document, result.failure.message, asked.awaited, byItself) {
                    tellOf(document, Tone.Failed, result.failure) { file -> "Could not save $file: ${result.failure.message}" }
                }
                is Written.Done -> {
                    document.notSaved = null
                    putAwayNotSaved(document)
                    if (result.encoding != encoding) {
                        tellOf(document, Tone.Warning) { file -> "$file now holds characters ${encoding.label} cannot, so it is saved as UTF-8" }
                        document.encoding = result.encoding
                    }
                    document.savedAs(result.saved, save)
                    // ktlint keeps what it read of an .editorconfig: one saved here is read again.
                    if (document.name == ".editorconfig") ditto.ide.code.ServiceFormatter.editorConfigSaved(document.file)
                    log.info("Saved ${document.path}")
                }
            }
        }
        // Waited for here, behind any write begun before it, so the file ends with the newest text.
        if (!inBackground) return written(ditto.ide.runBlockingDesktop(writeThread) { writeFile(shared, file, lines, length, separator, encoding, if (behind) onDisk[shared] ?: saved else saved) }).let { null }
        return writes.async {
            val result = writeFile(shared, file, lines, length, separator, encoding, if (behind) onDisk[shared] ?: saved else saved)
            kotlinx.coroutines.withContext(interfaceThread) { written(result) }
            result is Written.Done
        }.also { underWay[shared] = UnderWay(revision, file, encoding, separator, it, asked) }
    }

    /**
     * [document]'s save wrote nothing, and [why]: said by whoever [awaited] it, else told by [say]. One [byItself]
     * is said there once however often it is tried, and only once [SAY_MILLIS] went by with nobody else saying it: as the
     * keyboard leaves a tab, its host saves it by itself too, and says how that ended.
     */
    private fun failed(document: CodeDocument, why: String?, awaited: Boolean, byItself: Boolean, say: () -> CodeMessage) {
        if (why != document.notSaved) document.saidNotSaved = false
        document.notSaved = why
        if (awaited || !byItself) {
            document.saidNotSaved = true
            putAwayNotSaved(document)
            if (!awaited) document.toldNotSaved = say()
        } else if (!document.saidNotSaved) work.launch {
            delay(SAY_MILLIS)
            if (document.saidNotSaved || document.notSaved != why) return@launch
            document.saidNotSaved = true
            document.toldNotSaved = say()
        }
    }

    /** Puts away what was told of [document]'s failed save: it was written, or whoever asked for it now says why not. */
    private fun putAwayNotSaved(document: CodeDocument) {
        document.toldNotSaved?.let(host::putAway)
        document.toldNotSaved = null
    }

    /** Whether whoever asked for a write waits for how it ends, and says so itself. */
    private class Asked(var awaited: Boolean)

    /** A write of a document in the background, not yet [ended]: of its text at [revision], to [file]. */
    private class UnderWay(val revision: Long, val file: FilePath, val encoding: TextEncoding, val separator: String, val ended: kotlinx.coroutines.Deferred<Boolean>, val asked: Asked) {
        fun of(revision: Long, file: FilePath, encoding: TextEncoding, separator: String): Boolean =
            ended.isActive && revision == this.revision && file == this.file && encoding == this.encoding && separator == this.separator
    }

    /** What writing a document's file came to. */
    private sealed interface Written {
        class Done(val saved: SavedText, val encoding: TextEncoding) : Written
        object ChangedOnDisk : Written
        object Missing : Written
        class Failed(val failure: DiskFailure) : Written
    }

    /**
     * Writes [lines] to [file] in [encoding] (UTF-8 where it cannot hold them), unless the file no longer holds [saved]
     * or is gone; on any thread. Where the file is as it was when it held [saved] (its [Stamp]), it is not read again; the text is
     * encoded as it is written, line by line, with no copy of it made.
     */
    private fun writeFile(shared: CodeDocument.Shared, file: FilePath, lines: List<String>, length: Int, separator: String, encoding: TextEncoding, saved: SavedText): Written {
        val used = if (encoding.charset == TextCharset.UTF_8) encoding else encoding.charset.let { charset ->
            if (lines.all { charset.canEncode(it) } && (separator == "\n" || charset.canEncode(separator))) encoding else TextEncoding.UTF_8
        }
        return try {
            // A file another program changed since it was read is left alone, its text here unsaved.
            if (!holds(file, saved, separator, encoding)) {
                // One that is gone is written again only as the person says.
                if (!Disk.exists(file)) return Written.Missing.also { onDisk[shared] = saved }
                val disk = decode(Disk.bytes(file) ?: ByteArray(0))
                if (disk != null && !saved.contentEquals(lines(disk.text))) return Written.ChangedOnDisk.also { onDisk[shared] = saved }
            }
            writeWhole(file) { out -> used.write(out, lines, separator) }
            watched.updateIfPresent(shared) { Stamp.of(file) }
            val written = SavedText(lines, length)
            onDisk[shared] = written
            Written.Done(written, used)
        } catch (failure: DiskFailure) {
            onDisk[shared] = saved
            Written.Failed(failure)
        }
    }

    /**
     * Whether [file]'s bytes are [saved] as [encoding] and [separator] write it ([Disk.holds]). Where they are not (another
     * program changed it, or wrote it in other line ends or another encoding), the caller decodes the file to tell.
     */
    private fun holds(file: FilePath, saved: SavedText, separator: String, encoding: TextEncoding): Boolean = Disk.holds(file, saved.lines, separator, encoding)

    /** Saves [document] through its store, on the interface's thread, as its store asks. */
    private fun writeToStore(document: CodeDocument, awaited: Boolean, byItself: Boolean) {
        val bytes = bytesOf(document)
        try {
            // One that says only that it did not write has said why itself.
            val written = document.store!!.save(document, bytes)
            document.notSaved = null
            putAwayNotSaved(document)
            if (!written) return
            document.savedNow()
            log.info("Saved ${document.path}")
        } catch (failure: DiskFailure) {
            failed(document, failure.message, awaited, byItself) { tellOf(document, Tone.Failed, failure) { file -> "Could not save $file: ${failure.message}" } }
        }
    }

    // The documents being written in the background, which the file watch leaves alone until they are; and where they are written, one at a time.
    private val writing = Shared<CodeDocument.Shared, Int>()

    /** The newest of each document's writes in the background, while one is to end. */
    private val underWay = Shared<CodeDocument.Shared, UnderWay>()

    // What each document's file holds after the writes of it ended on the write thread, while more are still to end
    // ([writing]): what the next is checked against. Written on the write thread; let go on the interface's once none is left.
    private val onDisk = Shared<CodeDocument.Shared, SavedText>()
    private val writeThread = ioDispatcher.limitedParallelism(1)
    private val writes = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + writeThread)

    /** Formats [document] with its language's formatter (Reformat Code), off the interface's thread; text typed meanwhile wins. */
    fun reformat(document: CodeDocument): Job? {
        val formatter = CodeFormat.formatterFor(document.editor.language) ?: return null
        val text = document.editor.text
        val revision = document.editor.revision
        return work.launch {
            formatter.formatOffThread(text, document.file, document.editor.indent)
                .onSuccess { (after, edits) ->
                    if (document.editor.revision != revision) return@onSuccess
                    applyFormatted(document, text, after, edits)
                    tell("Formatted with ${formatter.name}", Tone.Good, document)
                }
                .onFailure { tell("${document.name} was not reformatted: ${formatter.reason(it)}", Tone.Failed, document) }
        }
    }

    /** Puts [formatted] in place of [before] in [document] by [edits] (the lines that differ), the selections kept among the code. */
    private fun applyFormatted(document: CodeDocument, before: String, formatted: String, edits: List<CodeFormat.Edit>) {
        if (edits.isEmpty()) return
        val editor = document.editor
        val buffer = editor.buffer
        fun place(offset: Int): Place {
            val head = formatted.substring(0, offset)
            return Place(head.count { it == '\n' }, offset - head.lastIndexOf('\n') - 1)
        }
        fun moved(at: Place) = place(CodeFormat.map(before, edits, formatted, buffer.offsetOf(at)))
        val after = editor.selections.map { Selection(moved(it.anchor), moved(it.caret)) }
        editor.change(EditKind.REFORMAT, edits.map { CodeEditor.Replacement(buffer.placeOf(it.start), buffer.placeOf(it.end), it.text) }, after)
    }

    /**
     * Follows a link clicked in [document]'s rendering: a web address opens in the browser, another file of the project
     * in the code editor, a place within the document is left to scrolling. The document the link opened, or null where none did.
     */
    fun follow(document: CodeDocument, link: String): CodeDocument? {
        if (link.startsWith("#")) return null
        val web = Regex("""^(https?|mailto):""", RegexOption.IGNORE_CASE)
        if (web.containsMatchIn(link)) {
            val opened = openOutside(link)
            if (!opened) tell("Could not open $link", Tone.Failed, document)
            return null
        }
        val target = formDecoded(link.substringBefore('#'))?.let { document.file.parent?.resolve(it) }
        if (target == null || !Disk.isFile(target)) {
            tellOf(document, Tone.Failed) { file -> "$link is not a file beside $file" }
            return null
        }
        // One kept from view or too large is told so as it is asked for.
        return openFile(target) ?: null.also {
            if (host.keptFromView(target) == null && tooLarge(target) == null) tell("${target.name} is not text, so it did not open in the code editor", Tone.Failed, document)
        }
    }

    /** Lets go of [document], dropping any text it has unsaved once its last view closes. */
    fun close(document: CodeDocument) {
        val shared = document.shared
        if (!shared.views.remove(document)) return
        val remaining = shared.views.firstOrNull()
        val index = documents.indexOf(document)
        if (remaining != null) {
            if (index >= 0) documents[index] = remaining
            if (front === document) front = remaining
            document.editor.close()
            return
        }
        if (index >= 0) documents.removeAt(index)
        idle.remove(shared)?.cancel()
        if (front === document) front = null
        putAwayNotSaved(document)
        watched.remove(shared)
        shared.close()
        document.store?.closed(document)
        document.editor.close()
    }

    /** When and how large a file was, as it is looked at for a change another program made. */
    internal data class Stamp(val modified: Long, val size: Long) {
        companion object {
            /** No file there. */
            val GONE = Stamp(-1, -1)

            fun of(file: FilePath): Stamp = GivenSources.of(file)?.let { Stamp(it.change, it.text.length.toLong()) } ?: if (Disk.exists(file)) Stamp(Disk.modified(file), Disk.size(file)) else GONE
        }
    }

    /** The files open that are none of the project's assets, which the project does not watch, each as last seen. */
    private val watched = Shared<CodeDocument.Shared, Stamp>()

    private val poller = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + ioDispatcher.limitedParallelism(1)).also {
        it.launch {
            while (isActive) {
                delay(POLL_MILLIS)
                poll()
            }
        }
    }

    /**
     * Off the interface's thread: each file open that changed on disk is read, and its document told on the interface's.
     * A file that would not read, or changed again while it was read, is looked at again next time; one grown too large
     * to open is let be. One gone is looked at again [GONE_MILLIS] later, as a program that writes a file anew takes the
     * old one away first, and its document told only where it is still gone.
     */
    private suspend fun poll() {
        val gone = ArrayList<Triple<CodeDocument.Shared, FilePath, Stamp>>()
        for ((shared, stamp) in watched.entries()) {
            if (writing.containsKey(shared)) continue
            try {
                val file = shared.file
                val now = Stamp.of(file)
                if (now == stamp) continue
                if (now == Stamp.GONE) {
                    // A source taken back was no file: its text stays in its tab.
                    if (GivenSources.isPlace(file)) continue
                    gone += Triple(shared, file, stamp)
                    continue
                }
                if (now.size > POLL_MAX_BYTES) {
                    watched.replace(shared, stamp, now)
                    if (stamp == Stamp.GONE) work.launch { shared.views.firstOrNull()?.let(::found) }
                    continue
                }
                val bytes = bytesOf(file) ?: continue
                if (Stamp.of(file) != now) continue
                watched.replace(shared, stamp, now)
                val read = decode(bytes)
                work.launch {
                    val document = shared.views.firstOrNull() ?: return@launch
                    found(document)
                    if (read != null) changedOnDisk(document, read, now)
                }
            } catch (failure: Exception) {
                log.error("Could not look at ${shared.path} for changes on disk: ${failure.message}", failure)
            }
        }
        if (gone.isEmpty()) return
        delay(GONE_MILLIS)
        for ((shared, file, stamp) in gone) {
            if (writing.containsKey(shared) || Stamp.of(file) != Stamp.GONE || watched[shared] != stamp) continue
            work.launch { if (watched[shared] == stamp) shared.views.firstOrNull()?.let { wentMissing(it, file) } }
        }
    }

    /** [document]'s [file] is gone: its text stays, and is written back only as the person says ([CodeDocument.missing]). */
    private fun wentMissing(document: CodeDocument, file: FilePath, say: Boolean = true) {
        if (!isOpen(document) || document.file != file) return
        // Seen gone, so a file there again is a change, however it is stamped.
        watched.updateIfPresent(document.shared) { Stamp.GONE }
        if (document.missing) return
        document.missing = true
        document.notSaved = MISSING.loc
        idle.remove(document.shared)?.cancel()
        putAwayNotSaved(document)
        if (say) document.toldNotSaved = tellOf(document, Tone.Warning) { file -> "$file was deleted, renamed or moved by another program; its text stays open here, and Save asks where to write it" }
        host.missing(document)
    }

    /** [document] has a file: the one that was gone is there again, or it is another's. */
    private fun found(document: CodeDocument) {
        if (!document.missing) return
        document.missing = false
        document.notSaved = null
        putAwayNotSaved(document)
        host.missing(document)
    }

    /**
     * [document]'s file held [read] when it was as [stamp] says: it reads it where nothing here is unsaved; else its text
     * stays, unsaved. Where it was saved since, what was read is no longer what the file holds, and is let be.
     */
    private fun changedOnDisk(document: CodeDocument, read: DecodedText, stamp: Stamp) {
        if (!isOpen(document) || watched[document.shared] != stamp) return
        val clean = lines(read.text)
        if (document.savedText.contentEquals(clean)) return
        if (document.dirty && !document.editor.buffer.contentEquals(clean)) {
            log.warning("${document.path} changed on disk while it has unsaved changes here; they stay, and it will not be saved over")
            return
        }
        document.encoding = read.encoding
        document.saved = clean
        document.editor.setText(read.text, EditKind.RELOAD)
        document.savedNow()
    }

    override fun close() {
        work.cancel()
        poller.cancel()
        for (doc in documents) {
            for (view in doc.shared.views) view.editor.close()
            doc.shared.close()
        }
        for (each in kept.values) (each as? AutoCloseable)?.close()
        if (!closed) LanguageServices.documentsClosed()
        closed = true
    }

    companion object {
        /**
         * The largest file the code editor opens, coloured, folded and edited whole (JetBrains IDEs stop at 20 MB; VS Code
         * warns at 50 and shows plain text past 20): streamed directly into packed [ditto.ide.code.TextBuffer] blocks so
         * files up to 1 GB open without allocating a full-file byte array or flat string (docs/ide-performance-targets.md).
         */
        const val MAX_BYTES = 1L shl 30

        /** Largest file size automatically re-read on disk-change polling without allocating a huge reload diff. */
        private const val POLL_MAX_BYTES = 100L shl 20

        /** How often files open that are no assets are looked at for a change on disk. */
        const val POLL_MILLIS = 1000L

        /** How long a failure of saving by itself waits for somebody else to say it before the log does. */
        const val SAY_MILLIS = 1000L

        /** Why a document whose file is gone was not saved. */
        private const val MISSING = "its file was deleted or moved. Save again to choose where to write it"

        /** How long a file has to be gone before its document says so. */
        const val GONE_MILLIS = 100L

        /** [text] with its line breaks as the code editor holds them, `\n` alone. */
        fun lines(text: String): String = if ('\r' in text) text.replace("\r\n", "\n").replace('\r', '\n') else text

        /** Why [file] is too large to open (as "120 MB"), or null where it is not. */
        fun tooLarge(file: FilePath): String? {
            val size = Disk.size(file)
            val most = LanguageModule.all.firstNotNullOfOrNull { it.largestFile(file.name) } ?: MAX_BYTES
            return if (size > most) "${size shr 20} MB, larger than the ${most shr 20} MB the code editor opens" else null
        }

        /** [file]'s bytes, or those of the source a program gives there ([GivenSources]); null where neither is. */
        private fun bytesOf(file: FilePath): ByteArray? = GivenSources.text(file)?.encodeToByteArray() ?: Disk.bytes(file)

        /** [file]'s text, where it is text and can be read. */
        fun decodeFile(file: FilePath): String? = bytesOf(file)?.let { decode(it)?.text }

        /**
         * [bytes] as text, and how they were written: UTF-16 where they begin with its byte-order mark, else UTF-8 (a
         * leading mark noted), else ISO 8859-1, which reads any bytes and writes them back unchanged. Null where they
         * are not text: a NUL among the first 8 KiB.
         */
        fun decode(bytes: ByteArray): DecodedText? {
            val first = if (bytes.isNotEmpty()) bytes[0].toInt() and 0xFF else -1
            val second = if (bytes.size > 1) bytes[1].toInt() and 0xFF else -1
            if (first == 0xFF && second == 0xFE) return DecodedText(TextCharset.UTF_16LE.decode(bytes, 2), TextEncoding(TextCharset.UTF_16LE, bom = true))
            if (first == 0xFE && second == 0xFF) return DecodedText(TextCharset.UTF_16BE.decode(bytes, 2), TextEncoding(TextCharset.UTF_16BE, bom = true))
            for (i in 0 until minOf(bytes.size, 8192)) if (bytes[i] == 0.toByte()) return null
            val bom = bytes.size >= 3 && first == 0xEF && second == 0xBB && (bytes[2].toInt() and 0xFF) == 0xBF
            val start = if (bom) 3 else 0
            // Checked as UTF-8 first, then made by String's own decoder, the JDK's fastest (ASCII a block at a time):
            // a 100 MB file in about a fifth of the time the reporting CharsetDecoder took, the same text either way.
            return if (validUtf8(bytes, start)) DecodedText(TextCharset.UTF_8.decode(bytes, start), TextEncoding(TextCharset.UTF_8, bom))
            else DecodedText(TextCharset.ISO_8859_1.decode(bytes), TextEncoding(TextCharset.ISO_8859_1, bom = false))
        }

        /** A text file streamed directly into packed [ditto.ide.code.TextBuffer] blocks, and how it was written. */
        class DecodedBuffer(val buffer: ditto.ide.code.TextBuffer, val encoding: TextEncoding)

        /**
         * Streams [file] directly into a [ditto.ide.code.TextBuffer] without holding the whole file in a [ByteArray] or
         * flat [String]: detects UTF-16 BOM, binary NUL in the first 8 KiB, UTF-8 (with or without BOM), and falls back
         * to ISO-8859-1 on invalid UTF-8 bytes, matching [decode] identically.
         */
        fun decodeStream(file: FilePath, chunkSize: Int = 1 shl 16): DecodedBuffer? {
            GivenSources.text(file)?.let { return DecodedBuffer(ditto.ide.code.TextBuffer(it), TextEncoding.UTF_8) }
            return decodeStream { onChunk -> Disk.readChunks(file, chunkSize, onChunk) }
        }

        internal fun decodeStream(readChunks: ((ByteArray, Int) -> Boolean) -> Boolean): DecodedBuffer? {
            val head = ByteArray(8192)
            var headLen = 0
            var binary = false
            var invalidUtf8 = false
            var encoding: TextEncoding? = null
            var builder: ditto.ide.code.TextBuffer.Builder? = null
            val carry = ByteArray(4)
            var carryLen = 0

            fun feedUtf8(bytes: ByteArray, from: Int, length: Int): Boolean {
                var off = from
                var len = length
                if (len == 0) return true
                if (carryLen > 0) {
                    val expected = utf8SeqLength(carry[0].toInt() and 0xFF)
                    val take = minOf(expected - carryLen, len)
                    bytes.copyInto(carry, carryLen, off, off + take)
                    carryLen += take
                    off += take
                    len -= take
                    if (carryLen < expected) return true
                    if (!validUtf8(carry, 0, expected)) {
                        invalidUtf8 = true
                        return false
                    }
                    builder!!.append(TextCharset.UTF_8.decode(carry, 0, expected))
                    carryLen = 0
                    if (len == 0) return true
                }
                val end = off + len
                val tail = incompleteUtf8Tail(bytes, off, end)
                val completeEnd = end - tail
                if (completeEnd > off) {
                    if (!validUtf8(bytes, off, completeEnd)) {
                        invalidUtf8 = true
                        return false
                    }
                    builder!!.append(TextCharset.UTF_8.decode(bytes, off, completeEnd - off))
                }
                if (tail > 0) {
                    bytes.copyInto(carry, 0, completeEnd, end)
                    carryLen = tail
                }
                return true
            }

            fun feedUtf16(bytes: ByteArray, from: Int, length: Int, charset: TextCharset): Boolean {
                val bigEndian = charset == TextCharset.UTF_16BE
                var off = from
                var len = length
                if (len == 0) return true
                if (carryLen > 0) {
                    if (carryLen == 1) {
                        carry[1] = bytes[off]
                        carryLen = 2
                        off++
                        len--
                    }
                    if (carryLen >= 2) {
                        val firstUnit = utf16Unit(carry, 0, bigEndian)
                        if (firstUnit.isHighSurrogate()) {
                            val take = minOf(4 - carryLen, len)
                            bytes.copyInto(carry, carryLen, off, off + take)
                            carryLen += take
                            off += take
                            len -= take
                            if (carryLen < 4) return true
                            builder!!.append(charset.decode(carry, 0, 4))
                            carryLen = 0
                        } else {
                            builder!!.append(charset.decode(carry, 0, 2))
                            carryLen = 0
                        }
                    }
                    if (len == 0) return true
                }
                val end = off + len
                var evenLen = len and 1.inv()
                if (evenLen >= 2 && utf16Unit(bytes, off + evenLen - 2, bigEndian).isHighSurrogate()) {
                    evenLen -= 2
                }
                if (evenLen > 0) {
                    builder!!.append(charset.decode(bytes, off, evenLen))
                }
                val rem = len - evenLen
                if (rem > 0) {
                    bytes.copyInto(carry, 0, off + evenLen, end)
                    carryLen = rem
                }
                return true
            }

            fun startFromHeader(): Boolean {
                val first = if (headLen > 0) head[0].toInt() and 0xFF else -1
                val second = if (headLen > 1) head[1].toInt() and 0xFF else -1
                if (first == 0xFF && second == 0xFE) {
                    encoding = TextEncoding(TextCharset.UTF_16LE, bom = true)
                    builder = ditto.ide.code.TextBuffer.Builder()
                    return feedUtf16(head, 2, headLen - 2, TextCharset.UTF_16LE)
                }
                if (first == 0xFE && second == 0xFF) {
                    encoding = TextEncoding(TextCharset.UTF_16BE, bom = true)
                    builder = ditto.ide.code.TextBuffer.Builder()
                    return feedUtf16(head, 2, headLen - 2, TextCharset.UTF_16BE)
                }
                for (i in 0 until headLen) {
                    if (head[i] == 0.toByte()) {
                        binary = true
                        return false
                    }
                }
                val bom = headLen >= 3 && first == 0xEF && second == 0xBB && (head[2].toInt() and 0xFF) == 0xBF
                encoding = TextEncoding(TextCharset.UTF_8, bom)
                builder = ditto.ide.code.TextBuffer.Builder()
                val start = if (bom) 3 else 0
                return feedUtf8(head, start, headLen - start)
            }

            val ok = readChunks { chunk, count ->
                if (encoding == null) {
                    val take = minOf(head.size - headLen, count)
                    chunk.copyInto(head, headLen, 0, take)
                    headLen += take
                    if (headLen < head.size) return@readChunks true
                    if (!startFromHeader()) return@readChunks false
                    val rest = count - take
                    if (rest > 0) {
                        val enc = encoding!!
                        return@readChunks when (enc.charset) {
                            TextCharset.UTF_8 -> feedUtf8(chunk, take, rest)
                            TextCharset.UTF_16LE, TextCharset.UTF_16BE -> feedUtf16(chunk, take, rest, enc.charset)
                            TextCharset.ISO_8859_1 -> { builder!!.append(TextCharset.ISO_8859_1.decode(chunk, take, rest)); true }
                        }
                    }
                    true
                } else {
                    val enc = encoding!!
                    when (enc.charset) {
                        TextCharset.UTF_8 -> feedUtf8(chunk, 0, count)
                        TextCharset.UTF_16LE, TextCharset.UTF_16BE -> feedUtf16(chunk, 0, count, enc.charset)
                        TextCharset.ISO_8859_1 -> { builder!!.append(TextCharset.ISO_8859_1.decode(chunk, 0, count)); true }
                    }
                }
            }
            if (!ok) return null
            if (binary) return null
            if (encoding == null && !startFromHeader()) {
                if (binary) return null
            }
            if (!invalidUtf8) {
                val enc = encoding!!
                if (carryLen > 0) {
                    when (enc.charset) {
                        TextCharset.UTF_8 -> invalidUtf8 = true
                        TextCharset.UTF_16LE, TextCharset.UTF_16BE -> builder!!.append(enc.charset.decode(carry, 0, carryLen))
                        TextCharset.ISO_8859_1 -> {}
                    }
                }
            }
            if (!invalidUtf8) return DecodedBuffer(builder!!.build(), encoding!!)

            // Invalid UTF-8 encountered: re-stream as ISO-8859-1 from byte 0 (matching decode()).
            val latin = ditto.ide.code.TextBuffer.Builder()
            val latinOk = readChunks { chunk, count ->
                latin.append(TextCharset.ISO_8859_1.decode(chunk, 0, count))
                true
            }
            if (!latinOk) return null
            return DecodedBuffer(latin.build(), TextEncoding(TextCharset.ISO_8859_1, bom = false))
        }

        private fun utf8SeqLength(lead: Int): Int = when {
            lead in 0xC2..0xDF -> 2
            lead in 0xE0..0xEF -> 3
            lead in 0xF0..0xF4 -> 4
            else -> 1
        }

        private fun incompleteUtf8Tail(bytes: ByteArray, off: Int, end: Int): Int {
            val maxBack = minOf(3, end - off)
            for (back in 1..maxBack) {
                val b = bytes[end - back].toInt() and 0xFF
                if ((b and 0xC0) != 0x80) {
                    val expected = utf8SeqLength(b)
                    return if (back < expected) back else 0
                }
            }
            return 0
        }

        private fun utf16Unit(bytes: ByteArray, at: Int, bigEndian: Boolean): Char {
            val first = bytes[at].toInt() and 0xFF
            val second = bytes[at + 1].toInt() and 0xFF
            return (if (bigEndian) (first shl 8) or second else (second shl 8) or first).toChar()
        }

        /**
         * Whether [bytes] from [start] to [end] are well-formed UTF-8, as a decoder that reports errors reads it (RFC 3629): no
         * overlong forms, no surrogates, nothing past U+10FFFF, no sequence cut short.
         */
        fun validUtf8(bytes: ByteArray, start: Int = 0, end: Int = bytes.size): Boolean {
            var i = start
            fun cont(at: Int) = at < end && (bytes[at].toInt() and 0xC0) == 0x80
            while (i < end) {
                val b = bytes[i].toInt()
                if (b >= 0) {
                    i++
                    continue
                }
                val lead = b and 0xFF
                when {
                    lead in 0xC2..0xDF -> {
                        if (!cont(i + 1)) return false
                        i += 2
                    }
                    lead in 0xE0..0xEF -> {
                        if (!cont(i + 1) || !cont(i + 2)) return false
                        val second = bytes[i + 1].toInt() and 0xFF
                        if (lead == 0xE0 && second < 0xA0) return false
                        if (lead == 0xED && second > 0x9F) return false
                        i += 3
                    }
                    lead in 0xF0..0xF4 -> {
                        if (!cont(i + 1) || !cont(i + 2) || !cont(i + 3)) return false
                        val second = bytes[i + 1].toInt() and 0xFF
                        if (lead == 0xF0 && second < 0x90) return false
                        if (lead == 0xF4 && second > 0x8F) return false
                        i += 4
                    }
                    else -> return false
                }
            }
            return true
        }

        /** Writes [bytes] to [file] whole or not at all ([Disk.writeWhole]). */
        fun writeWhole(file: FilePath, bytes: ByteArray) = Disk.writeWhole(file) { it(bytes) }

        /** [file] made to hold what [write] writes, whole or not at all ([Disk.writeWhole]). */
        fun writeWhole(file: FilePath, write: (out: (ByteArray) -> Unit) -> Unit) = Disk.writeWhole(file, write)
    }
}

/**
 * A text file open: its code, and where the caret is. Its tab names it and marks it unsaved, and Ctrl+S saves it, so
 * no bar above it says so again; a document whose language shows it other ways too (Markdown live or rendered, a
 * table) has a [DocumentSwitch] floating over it for which shows.
 */
@Composable
fun CodeDocumentPanel(documents: CodeDocuments, document: CodeDocument, modifier: Modifier = Modifier) {
    val editor = document.editor
    val focus = remember(document) { FocusRequester() }
    LaunchedEffect(document) { OpenTrail.step("panel shown as ${document.modes?.shownView?.name?.lowercase() ?: "source"}", document.file.name) }
    // Brought forward to take the keys, its view takes them, once its focus node is made (CodeView, MarkdownLive).
    // Its count read whether it takes them or not, so a later call to take them ([CodeDocument.takeKeyboard]) is seen.
    val reveals = document.reveals
    val takeKeys = if (document.takesKeys) reveals else 0
    // Saved by itself where it goes so: as the window loses the keyboard, and as the tab goes (another comes forward).
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (!windowFocused) {
            document.altHeld = false
            documents.autoSaveAllSoon()
        }
    }
    DisposableEffect(document) { onDispose { documents.autoSave(document, inBackground = true) } }
    Column(modifier.background(Theme.colors.panel).onFocusChanged {
        if (it.hasFocus) documents.focused(document) else {
            document.altHeld = false
            documents.autoSave(document, inBackground = true)
        }
    }) {
        val modes = document.modes
        val module = LanguageModule.of(document.editor.language)
        CodeThemes.ensureLoaded()
        // The formatter made ready while the file is read, where saving formats it.
        if (CodeFormat.onSave(editor.language)) CodeFormat.formatterFor(editor.language)?.let { LaunchedEffect(Unit) { it.warm() } }
        // Alt held shows the selection bar's keys on its buttons; read from the keys that reach the text, and let go of with the keyboard.
        DisposableEffect(document) { onDispose { document.altHeld = false } }
        val onKey: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { event ->
            document.altHeld = event.isAltPressed
            val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
            val chord = chordOf(event)
            // Reformat Code as IntelliJ binds it: Ctrl+Alt+L, Cmd+Option+L; not AltGr+L, which types on some keyboards.
            val altGraph = event.altGraph
            val reformat = (event.isCtrlPressed || event.isMetaPressed) && event.isAltPressed && !event.isShiftPressed && !altGraph
            // A Markdown tab's formatting keys come first, as the keys page has them.
            if (event.type == KeyEventType.KeyDown && chord != null && documents.host.keys?.press(document, chord) == true) {
                true
            } else if (event.type == KeyEventType.KeyDown && control && !event.isShiftPressed && event.key == Key.S && !document.asksWhere) {
                documents.saveSoon(document)
                true
            } else if (event.type == KeyEventType.KeyDown && reformat && event.key == Key.L && CodeFormat.formatterFor(editor.language) != null) {
                documents.reformat(document)
                true
            } else if (
                // Find Usages as IntelliJ binds it, Alt+F7 (Option+F7), where no keymap answers it.
                event.type == KeyEventType.KeyDown && event.key == Key.F7 && event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed && !event.isShiftPressed &&
                CodeEditor.FIND_USAGES !in editor.keymapCommands && document.commands.findUsages != null
            ) {
                document.commands.findUsages?.invoke(editor.primary.caret)
                true
            } else {
                false
            }
        }
        // Problems, hints and usage counts, from the last analysis or check (shared across split views of the same file;
        // occurrence stripes stay per view, and buffer edits shift shared marks once in CodeDocument.Shared).
        val marks = remember(document) { DocumentMarks(document.shared.marks) }
        val scope = rememberCoroutineScope()
        // Its language's analysis, where it has one here.
        val analysis = remember(document, editor.language) { LanguageModule.analysisOf(document, documents, scope, marks) }
        val inspecting = remember(analysis) { analysis?.inspect?.let { inspect -> InspectState(editor, scope) { at -> inspect(at, true) } } }
        val inspects = { event: androidx.compose.ui.input.key.KeyEvent -> chordOf(event)?.let { documents.host.keys?.runsCode(CodeEditor.INSPECT, it) } == true }
        // Coloured by keys, the highlighter paints them as IntelliJ does where the theme styles their key (a JetBrains
        // scheme's wave, or an unresolved name's colour); the view adds the gutter, the message and the scrollbar's
        // tick. Where the theme styles it not at all (a VS Code theme has no diagnostic keys), the view underlines
        // it, so no problem goes unmarked.
        // Misspelled words, read away from the interface's thread once typing rests, as the system's checker says.
        val spelling = remember(document) { ditto.ide.code.SpellMarks(editor) }
        val spellMenu = remember(document) { EditorMenuState(editor, spelling, { document.commands }) { id -> documents.host.keys?.ofCode(document, id) } }
        EditorMenu(spellMenu)
        LaunchedEffect(spelling) { spelling.follow() }
        // The project's own words (its names, and its libraries' classes) are right in its prose: read once per project, away from the interface's thread.
        LaunchedEffect(documents.host.root, toolkit.ui.spell.SpellChecking.enabled) {
            if (toolkit.ui.spell.SpellChecking.enabled) ditto.ide.code.ProjectSpelling.learn(documents.host.root)
        }
        // The words misspelled stand only while the text is as it was checked, so the marks with them are made only then.
        val misspelled = spelling.marks()
        val problems = marks.problems
        val shown = remember(problems, misspelled) { if (misspelled.isEmpty()) problems else ditto.ide.code.anchoredMarks(problems.toList() + misspelled) }
        analysis?.Run()
        // What it says of a refactoring under way, for a status line outside this panel ([DocumentStatus]).
        DisposableEffect(document, analysis) {
            document.analysis = analysis
            onDispose { if (document.analysis === analysis) document.analysis = null }
        }
        val shownView = modes?.shownView as? CodeDocumentView
        val find = remember(document) { FindState(editor) }
        // Find reads the source: where the source or a view that finds in it shows.
        val searchable = modes == null || modes.sourceShown || shownView?.findsInSource == true
        androidx.compose.runtime.SideEffect {
            editor.keymapCommands = documents.host.keys?.keymapCommands.orEmpty()
            find.keys = documents.host.keys?.let { keys -> { id, event -> chordOf(event)?.let { keys.runsCode(id, it) } == true } }
            document.commands = CodeCommands(
                goToDefinition = analysis?.goToDefinition, rename = analysis?.rename,
                findUsages = analysis?.findUsages?.let { f -> { place -> f(place, false) } },
                goToImplementation = analysis?.goToImplementation, parameterInfo = analysis?.parameterInfo,
                inspect = inspecting?.let { it::show }, inspectHold = inspecting?.hold, inspectionShown = { inspecting?.shown?.inspection },
                introduceVariable = analysis?.introduceVariable, extractFunction = analysis?.extractFunction, inline = analysis?.inline,
                find = if (searchable) find::open else null, findStep = if (searchable) find::step else null,
                findInFiles = { documents.projectFind.open(editor.primary.takeIf { !it.empty }?.let(editor::selected)) },
                expandMacro = analysis?.expandMacro,
                fileStructure = (analysis?.structure ?: outline(editor))?.let { find -> { documents.structure.open(editor, find) } },
                goToSymbol = documents.symbols?.let { symbols -> { symbols.open(editor.primary.takeIf { !it.empty }?.let(editor::selected)) } },
                complete = analysis?.complete,
                showIntentions = analysis?.showIntentions, intentionsUsable = { analysis?.intentionsUsable == true },
                findShown = { find.visible },
                intentionsOffered = { analysis?.intentionsOffered }, parameterInfoShown = { analysis?.parameterInfoShown },
                macroExpansionShown = { analysis?.macroExpansionShown },
                bulb = { analysis?.bulb },
                marks = marks,
                offered = { analysis?.offered },
            )
        }
        val panel = CodePanel(documents, document, focus, takeKeys, onKey, spelling, spellMenu::request, find)
        var switchReach by remember(document) { mutableStateOf(0.dp) }
        val density = LocalDensity.current
        val pill = LocalStatusPill.current
        val foot = remember(document) { DocumentFoot { documents.projectFind.left ?: documents.usages.left } }
        CompositionLocalProvider(
            LocalCodePanel provides panel, LocalSwitchRoom provides if (modes != null) SWITCH_ROOM else 0.dp, LocalSwitchReach provides switchReach,
            LocalDocumentFoot provides foot, LocalStatusRoom provides if (pill && modes?.sourceShown == false) STATUS_ROOM else 0.dp,
        ) {
            val switching = rememberResting()
            val switch: @Composable (Modifier) -> Unit = { at -> if (modes != null) Box(at.onSizeChanged { switchReach = with(density) { it.width.toDp() } + 12.dp }.padding(top = 12.dp, end = 20.dp)) { DocumentSwitch(modes, switching) { document.takeKeyboard() } } }
            val status: @Composable BoxScope.() -> Unit = {
                if (pill) StatusPill(Modifier.givesKeyboard(document)) {
                    DocumentPlace(document)
                    analysis?.Status()
                    DocumentFacts(document)
                }
            }
            documents.symbols?.let { GoToSymbolPopup(it) }
            FileStructurePopup(documents.structure)
            val source: @Composable (Modifier) -> Unit = { sourceModifier -> Box(sourceModifier) {
                CodeView(
                    editor, CodeThemes.current, Modifier.fillMaxSize(), topRoom = LocalSwitchRoom.current, corner = { foot.corner(density) }, marks = shown, hints = marks.hints, stripes = marks.stripes,
                    visions = marks.visions, onVision = { vision -> analysis?.findUsages?.invoke(vision.target, true) },
                    bulb = analysis?.bulb, onBulb = { analysis?.onBulb() }, onBlur = { analysis?.onBlur() }, focusRequester = focus, takeKeys = takeKeys,
                    onKey = { event -> inspecting?.key(event, inspects) == true || analysis?.key(event) == true || find.escapeKey(event) || onKey(event) || find.editorKey(event) || documents.projectFind.editorKey(event, editor) },
                    onTyped = { typed -> analysis?.typed(typed) },
                    onGoTo = analysis?.let { a -> (a.goToDefinition ?: a.followLink)?.let { go -> { place -> a.closeCompletion(); go(place) } } },
                    inspect = analysis?.inspect, inspecting = inspecting,
                    linkable = analysis?.linkable,
                    linkAt = analysis?.linkAt,
                    onContextMenu = spellMenu::request,
                ) { layout -> analysis?.Popups(layout) }
                // Beside a preview both stay with the source.
                status()
                if (!find.visible) switch(Modifier.align(Alignment.TopEnd))
                EditorFindPanel(find, editor) { focus.requestFocus() }
            } }
            Box(Modifier.weight(1f)) {
                if (modes == null) source(Modifier.fillMaxSize()) else {
                    DocumentModeContent(modes, Modifier.fillMaxSize(), choice = {}, source = source)
                    val view = modes.shownView as? CodeDocumentView
                    // Find in a view that finds in the source; beside the source it is the source's.
                    val findsInView = !modes.sourceShown && view?.findsInSource == true
                    if (!modes.sourceShown && view?.coversSwitch != true && !(findsInView && find.visible)) switch(Modifier.align(Alignment.TopEnd))
                    if (!modes.sourceShown) status()
                    module?.let { FootBar(Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp).padding(bottom = 12.dp)) { it.Floating(document) } }
                    view?.run { Floats() }
                    if (findsInView) EditorFindPanel(find, editor) { focus.requestFocus() }
                }
                ProjectFindPopup(documents.projectFind)
                FindUsagesPopup(documents.usages)
            }
        }
    }
}


/** What IntelliJ's code vision says of [count] usages: "no usages", "1 usage", "4 usages". */
internal fun usagesText(count: Int): String = if (count == 0) "no usages".loc else "{count} usage".loc(count, "{count} usages")


/** The declarations of [editor]'s text as its language's own outline reads them, for File Structure; null for none. */
internal fun outline(editor: CodeEditor): (suspend () -> List<StructureNode>)? =
    LanguageModule.of(editor.language)?.outline?.let { read -> outlined(editor, read) }

/** [read] of [editor]'s text as it stands when asked, off the interface's thread. */
private fun outlined(editor: CodeEditor, read: (String) -> List<StructureNode>): suspend () -> List<StructureNode> = {
    val text = editor.text
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { read(text) }
}
