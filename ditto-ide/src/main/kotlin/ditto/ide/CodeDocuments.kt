package ditto.ide

import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import ditto.ide.table.DelimitedFormat
import ditto.ide.table.TableState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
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
import toolkit.ui.DOCUMENT_TOOLBAR_HEIGHT
import toolkit.ui.Icon
import toolkit.ui.IconButton
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.LabelledIconButton
import toolkit.ui.Theme
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.swing.Swing
import toolkit.ui.AutoSave
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeMark
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.CodeThemes
import ditto.ide.code.CodeView
import ditto.ide.code.EditKind
import ditto.ide.code.FileLanguages
import ditto.ide.code.Language
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.CodeFormat
import ditto.ide.code.kotlin.KotlinFormat
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.MarkdownLanguage
import ditto.ide.markdown.MarkdownLive
import ditto.ide.markdown.MarkdownView
import toolkit.files.AtomicFiles
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.readBytes

/** A problem a language's own checks find in its text (TOML's, JSON's): from [start] to [end], offsets of the text. */
private class TextProblem(val start: Int, val end: Int, val error: Boolean, val message: String)

/**
 * A text file open in the code editor, in its language: saved straight to its file, or, where it has a [store], through
 * that, as a host program may keep a document's unsaved text apart from its file.
 */
class CodeDocument internal constructor(
    private val documents: CodeDocuments,
    path: String,
    text: String,
    saved: String,
    file: Path,
    encoding: TextEncoding,
    /** Where its text is kept other than its file alone; null for a plain file. */
    val store: TextStore? = null,
    /** Whether it is read and not edited, as a library's source is. */
    val readOnly: Boolean = false,
) {
    /** What its menu and keys can do that its views know (go to definition, rename), set by the panel showing it. */
    var commands: CodeCommands = CodeCommands()

    /** Whether its text, as its analysis last checked it, has errors: false until one has, and for a language with none. */
    var hasErrors by mutableStateOf(false)
        internal set

    /** Its problems as its view marks them, moving with each edit; none while no view shows it. */
    var problems: ditto.ide.code.Anchored<ditto.ide.code.CodeMark> by mutableStateOf(ditto.ide.code.Anchored.none())
        internal set

    /** What the Markdown selection bar over its text shows of the keyboard, and the menu it has open. */
    val bar = ditto.ide.markdown.MarkdownBarState()

    /** Its keys, as every host runs and lists them ([IdeKeys.actionsOf]), made once its language is known. */
    val keyActions: List<toolkit.appshell.keys.KeyAction> by lazy { IdeKeys.actionsOf(this) }

    /** How its file is written, which its text is saved in again: UTF-8 with or without a byte-order mark, or others. */
    var encoding: TextEncoding = encoding
        internal set

    /** Where it lies, as shown: an asset's path, or a file's path from the host's directory. */
    var path by mutableStateOf(path)
        internal set

    var file: Path by mutableStateOf(file.toAbsolutePath().normalize())
        internal set

    /**
     * Whether it was never saved, as New makes one: [file] is where Save as offers it first, and nothing writes there
     * until the person chooses where ([CodeDocuments.savedAs]).
     */
    var untitled by mutableStateOf(false)
        internal set

    val editor = CodeEditor(text, FileLanguages.shared.also { it.refresh() }.languageOf(this.file), readOnly)

    init {
        editor.buffer.listen { change ->
            if (sameAtLines) {
                changedTo = widened(changedTo, change)
                changedFrom = minOf(changedFrom, change.start.line)
            }
            if (saving) {
                savingTo = widened(savingTo, change)
                savingFrom = minOf(savingFrom, change.start.line)
            }
        }
    }

    // The last line of a range of changed lines that also holds what [change] changed, in the lines as they now stand.
    private fun widened(to: Int, change: ditto.ide.code.TextChange): Int =
        maxOf(change.newEnd.line, if (to > change.oldEnd.line) to + change.lineDelta else change.newEnd.line)

    // The lines changed since the text was taken to be written ([beginSave]), in the lines as they stand.
    private var saving = false
    private var savingFrom = Int.MAX_VALUE
    private var savingTo = -1
    private var saves = 0
    private var lastSave = 0

    /**
     * Its text as it stands is about to be written: the lines changed from now on are what can differ from it once
     * [savedAs] says it was. Returns the save's number, which [savedAs] is given.
     */
    internal fun beginSave(): Int {
        saving = true
        savingFrom = Int.MAX_VALUE
        savingTo = -1
        return ++saves
    }

    /**
     * Its file now holds [text], its text as it stood at [beginSave]: that is what is saved, and the unsaved mark compares
     * only the lines changed since, never the whole text again.
     */
    internal fun savedAs(text: SavedText, save: Int) {
        // A later save already ended: its text is the file's.
        if (save < lastSave) return
        lastSave = save
        savedText = text
        // Another save begun since knows only the changes made after it: this one's text is compared whole.
        if (!saving || save != saves) return
        saving = false
        sameAtLines = true
        changedFrom = savingFrom
        changedTo = savingTo
        dirtySaved = text
        dirtyRevision = -1
    }

    /** Whether its language was set by hand ([FileLanguages]), not found from its name. */
    var languageChosen by mutableStateOf(FileLanguages.shared.chosen(this.file) != null)
        private set

    /**
     * Reads it in [language] from now on, and opens it so again; null for the language it is detected in. For [everyFile],
     * every file with its extension is read so (this one included, its own choice dropped), open or not; null sets them
     * back to the language their name says.
     */
    fun chooseLanguage(language: Language?, everyFile: Boolean = false) {
        val languages = FileLanguages.shared
        val extension = FileLanguages.extensionOf(file.fileName.toString())
        if (everyFile && extension != null) {
            languages.choose(file, null)
            languages.associate(extension, language)
            documents.languagesChanged()
        } else {
            languages.choose(file, language)
        }
        languageChosen = languages.chosen(file) != null
        editor.language = languages.languageOf(file)
    }

    /** Reads it again in the language [FileLanguages] gives it, as one chosen for its whole extension changes. */
    internal fun relanguage() {
        languageChosen = FileLanguages.shared.chosen(file) != null
        editor.language = FileLanguages.shared.languageOf(file)
    }

    /** How a Markdown file shows: Live (WYSIWYG) by default, or its source, or rendered. */
    var markdownMode by mutableStateOf(MarkdownMode.LIVE)

    /** A file of delimiter-separated values (CSV, TSV) as a table, made as it opens ([prepareTable]) or first shows; null for any other file. */
    val table: TableState?
        get() {
            prepareTable()
            return madeTable
        }

    /** Finds a table's records, where it is one: as the file opens, on the thread the host opens files on, so its first frame need not. */
    fun prepareTable() {
        if (tableMade || !DelimitedFormat.isTable(file.fileName.toString())) return
        tableMade = true
        madeTable = TableState(editor, file.fileName.toString())
    }
    private var madeTable: TableState? = null
    private var tableMade = false

    /** Whether a table's file shows as its table (by default) or its text. */
    var tableShown by mutableStateOf(true)

    /** What its file holds, as lines: those of its text as it was read or written, shared with its text where they are still the same. */
    internal var savedText: SavedText by mutableStateOf(if (text === saved) SavedText(editor.buffer.snapshot(), editor.buffer.length) else SavedText.of(saved))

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
    val dirty: Boolean
        get() {
            val revision = editor.revision
            val saved = savedText
            if (revision != dirtyRevision || saved !== dirtySaved) {
                val buffer = editor.buffer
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
    // Its text as read is what its file holds: known without comparing them, which for a large file is a frame's time.
    private var dirtyRevision = if (text === saved) editor.revision else -1L
    private var dirtySaved: SavedText? = if (text === saved) savedText else null
    private var dirtyNow = false

    // The lines changed since the text was last found to be what is saved ([sameAtLines]), in the text's lines as they stand.
    private var sameAtLines = text === saved
    private var changedFrom = Int.MAX_VALUE
    private var changedTo = -1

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

    val undo: UndoStack get() = editor.undo
    val text: String get() = editor.text

    fun save() = documents.save(this)

    /** [save] as saving by itself does it ([AutoSave]): whole, never formatted. */
    fun autoSave() = documents.autoSave(this)

    /** Lets go of it, dropping any text it has unsaved, as its tab closes. */
    fun close() {
        documents.close(this)
        madeTable?.close()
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

    /** Saves [document]'s text: whether it was written. */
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
    val root: Path

    /** Where the Kotlin its files hold is compiled from, the module's sources; null for none. */
    val sourceDirectory: Path?

    val log: CodeLog

    /** Brings [document] to the front, opening its tab where it has none. */
    fun show(document: CodeDocument)

    /** Find in Files over [root], which every editor of the application shares. */
    val projectFind: ProjectFindState

    /**
     * Why the host keeps [file]'s source from view, where it does (as an engine keeps its own sensitive sources from
     * those who turned showing them off): said in the log instead of opening it. Null, by default, where it opens.
     */
    fun keptFromView(file: Path): String? = null

    /** [document], a preview's, was kept: its code took the keyboard by a click or a key ([CodeDocuments.focused]). */
    fun kept(document: CodeDocument) {}

    /**
     * How the host's keymap reaches its documents ([DocumentKeys]): their keys run as the person bound them, and their
     * menus and selection bar write those keys. Null for a host with no keymap, whose editors answer their own keys.
     */
    val keys: DocumentKeys? get() = null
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

/** How a text file is written: its character set, and whether it begins with a byte-order mark. */
data class TextEncoding(val charset: Charset, val bom: Boolean) {
    /** [lines], each ended but the last by [separator], to [out] as the file would hold them, with no copy of the whole text made. */
    fun write(out: java.io.OutputStream, lines: List<String>, separator: String) {
        if (bom) out.write(mark)
        val writer = java.io.OutputStreamWriter(out, charset)
        for ((i, line) in lines.withIndex()) {
            if (i > 0) writer.write(separator)
            writer.write(line)
        }
        // Closed, not only flushed: a lone surrogate at the end is written (as `?`), as encode writes it.
        writer.close()
    }

    private val mark: ByteArray get() = when (charset) {
        Charsets.UTF_16LE -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        Charsets.UTF_16BE -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        else -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }

    /** [text] as the file would hold it. */
    fun encode(text: String): ByteArray {
        val body = text.toByteArray(charset)
        return if (bom) mark + body else body
    }

    /** What the status row calls it, as VS Code does. */
    val label: String get() = when (charset) {
        Charsets.UTF_8 -> if (bom) "UTF-8 with BOM" else "UTF-8"
        Charsets.UTF_16LE -> "UTF-16 LE"
        Charsets.UTF_16BE -> "UTF-16 BE"
        else -> charset.displayName()
    }

    companion object {
        val UTF_8 = TextEncoding(Charsets.UTF_8, bom = false)
    }
}

/** A text file's text as read, and how the file was written. */
class DecodedText(val text: String, val encoding: TextEncoding)

/**
 * The text files open in the code editor, for one [host]. A file with a store (as a host program may give it) keeps its unsaved text
 * there; a plain file saves to its file, refusing to write over a change another program made to it since it was read.
 * A file is saved as it was written (its character set, its byte-order mark and its line breaks), and written whole or
 * not at all; one that changes on disk while open reads its new text where nothing here is unsaved.
 */
class CodeDocuments(val host: CodeHost) : AutoCloseable {
    /** Work the documents start that outlives a panel (a save waiting for ktlint), on the interface's thread. */
    private val work = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Swing)
    val log: CodeLog get() = host.log

    val documents = mutableStateListOf<CodeDocument>()

    /** The document last brought to the front or given the keyboard, where a jump starts from. */
    var front: CodeDocument? = null
        private set

    /** Where jumps left the caret, to go back and forward through. */
    val navigation = Navigation(this)

    /** Find Usages (Alt+F7), which every code editor here shares. */
    val usages = FindUsagesState({ host.root }, { file -> openFile(file)?.editor }) { jump -> navigation.jump(jump) }

    /** [document] has the keyboard, as its code is clicked into. */
    fun focused(document: CodeDocument) {
        // The keyboard came to its code by a click or a key, not by being opened from the file pane: it is kept.
        document.preview = false
        host.kept(document)
        // Another file coming forward leaves the one before as it is: saved, where saving goes by itself.
        front?.takeIf { it !== document }?.let(::autoSave)
        front = document
    }

    /** Each document's wait for the files to be left alone, which a change starts anew. */
    private val idle = java.util.IdentityHashMap<CodeDocument, Job>()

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
        idle.remove(document)?.cancel()
        if (AutoSave.enabled && document.dirty && !document.readOnly && document in documents) write(document, inBackground)
    }

    /**
     * [autoSave], waited for without holding the interface's thread: written in the background, its document told, then
     * this returns whether its text as it stood was written (or needed no writing). Text typed meanwhile stays unsaved.
     */
    suspend fun autoSaveAndWait(document: CodeDocument): Boolean {
        idle.remove(document)?.cancel()
        if (!AutoSave.enabled || !document.dirty || document.readOnly || document !in documents) return !document.dirty
        return write(document, inBackground = true)?.await() ?: !document.dirty
    }

    /** [autoSave] of every document open, written once it returns: before a game runs. */
    fun autoSaveAll() = documents.toList().forEach(::autoSave)

    /** [autoSave] of every document open, written in the background: as the window loses the keyboard. */
    fun autoSaveAllSoon() = documents.toList().forEach { autoSave(it, inBackground = true) }

    /** Starts [document]'s wait anew after a change, at the end of which it is saved. */
    private fun scheduleAutoSave(document: CodeDocument) {
        idle.remove(document)?.cancel()
        if (!AutoSave.enabled || !document.dirty || document.readOnly || document.untitled) return
        idle[document] = work.launch {
            AutoSave.wait(AutoSave.idleSeconds * 1000L)
            idle.remove(document)
            autoSave(document, inBackground = true)
        }
    }

    /**
     * A document whose text [store] keeps, open with [text] (its unsaved text, or what is saved), [saved] what its file
     * holds: shown as [path], read as [file] for its language and its directory.
     */
    fun adopt(path: String, text: String, saved: String, file: Path, encoding: TextEncoding, store: TextStore): CodeDocument =
        CodeDocument(this, path, text, saved, file, encoding, store).also { opened ->
            documents += opened
            opened.editor.onChange = { changed(opened) }
        }

    /** Every open document read again in its language, as the language of a whole extension was chosen. */
    internal fun languagesChanged() = documents.forEach(CodeDocument::relanguage)

    /**
     * A new document, never saved ([CodeDocument.untitled]), shown as [name]: empty, read as plain text until saved
     * under a name, [file] where Save as offers it first.
     */
    fun untitled(name: String, file: Path): CodeDocument =
        CodeDocument(this, name, "", "", file, TextEncoding.UTF_8).also { made ->
            made.untitled = true
            documents += made
        }

    /**
     * [document], never saved, was written to [file] holding [text]: [file]'s from now on, read in the language its name
     * says, what was written saved and an edit made meanwhile still unsaved.
     */
    fun savedAs(document: CodeDocument, file: Path, text: String) {
        val normal = file.toAbsolutePath().normalize()
        val root = host.root.toAbsolutePath().normalize()
        moved(document, if (normal.startsWith(root)) root.relativize(normal).joinToString("/") else normal.toString(), normal)
        document.untitled = false
        document.saved = lines(text)
        watched[document] = Stamp.of(normal)
        document.relanguage()
    }

    /** [document] moved: shown as [path] from now on, its file [file]. */
    fun moved(document: CodeDocument, path: String, file: Path) {
        document.path = path
        document.file = file.toAbsolutePath().normalize()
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
     * [readOnly], it is read and not edited: a library's source always is, however it is opened. A file the host keeps
     * from view ([CodeHost.keptFromView]) does not open.
     */
    fun openFile(file: Path, readOnly: Boolean = ditto.ide.code.kotlin.LibrarySources.isLibrarySource(file), takeKeys: Boolean = true): CodeDocument? {
        val wanted = file.toAbsolutePath().normalize()
        OpenTrail.step("open requested", wanted.name)
        val document = documents.firstOrNull { it.file == wanted } ?: run {
            host.keptFromView(wanted)?.let { why ->
                log.info(why)
                return null
            }
            tooLarge(wanted)?.let {
                log.warning("${wanted.name} is $it, so the code editor does not open it")
                return null
            }
            val stamp = Stamp.of(wanted)
            val read = decode(runCatching { wanted.readBytes() }.getOrNull() ?: return null) ?: return null
            OpenTrail.step("read and decoded (${read.text.length} characters)", wanted.name)
            val root = host.root.toAbsolutePath().normalize()
            val path = if (wanted.startsWith(root)) root.relativize(wanted).joinToString("/") else wanted.toString()
            // Its text as read is what is saved: the lines of one are those of the other, `\r\n` or not.
            CodeDocument(this, path, read.text, read.text, wanted, read.encoding, readOnly = readOnly).also {
                it.prepareTable()
                documents += it
                watched[it] = stamp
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
    fun change(file: Path, title: String, change: (String) -> String?): FileChange? {
        val wanted = file.toAbsolutePath().normalize()
        documents.firstOrNull { it.file == wanted }?.let { open ->
            if (open.readOnly) return null
            val next = change(open.text)?.takeIf { it != open.text } ?: return null
            val before = open.editor.undo.nextUndo
            open.editor.setText(next, title, title)
            // Its own step, never one it was folded into.
            return open.editor.undo.nextUndo?.takeIf { it !== before }?.let { FileChange(open.name, open.editor.undo, it) }
        }
        val bytes = runCatching { Files.readAllBytes(wanted) }.getOrNull() ?: return null
        val read = decode(bytes) ?: return null
        val lineEnd = when {
            "\r\n" in read.text -> "\r\n"
            '\r' in read.text -> "\r"
            else -> "\n"
        }
        val text = read.text.replace("\r\n", "\n").replace('\r', '\n')
        val next = change(text)?.takeIf { it != text } ?: return null
        val written = ModuleChange.written(this, wanted, bytes, read.encoding, if (lineEnd == "\n") next else next.replace("\n", lineEnd), title) ?: return null
        return FileChange(wanted.fileName.toString(), null, written)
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
    val sourceDirectory: Path? get() = host.sourceDirectory

    /** Every file open here, with its text as it stands, unsaved edits included. */
    fun openTexts(): Map<Path, String> = documents.associate { it.file to it.editor.text }

    /** Find in Files over the host's directory. */
    val projectFind: ProjectFindState get() = host.projectFind

    /** The Kotlin files and dialects' files of declarations open here, each with its text as it stands, unsaved edits included. */
    fun openKotlin(): Map<Path, String> = documents.filter { ditto.ide.code.kotlin.KotlinColouring.colours(it.file) }.associate { it.file to it.editor.text }

    /**
     * The shaders' names, as Slang's own completion and going to definitions find them ([SlangIndex]): a module imported
     * from beside its shader or from the directory open, read from its open document where it is one.
     */
    val slang: SlangIndex by lazy {
        SlangIndex(host.root, emptyList()) { file -> documents.firstOrNull { it.file.toAbsolutePath().normalize() == file }?.editor?.text }
    }

    private fun changed(document: CodeDocument) {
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
        if (encoding.charset != Charsets.UTF_8 && !encoding.charset.newEncoder().canEncode(text)) {
            log.warning("${document.path} now holds characters ${encoding.label} cannot, so it is saved as UTF-8")
            document.encoding = TextEncoding.UTF_8
        }
        return document.encoding.encode(text)
    }

    /**
     * Writes [document]'s text to its file, as the file was written; every other unsaved edit stays so. Its language's
     * formatter lays it out first where Preferences ▸ Code says so, as one step that undoes on its own (here, waiting
     * for it, as closing and saving everything need the file written when this returns).
     */
    fun save(document: CodeDocument) {
        if (!document.dirty) return
        formatterOnSave(document)?.let { formatter ->
            val text = document.editor.text
            formatter.format(text, document.file, document.editor.indent)
                .onSuccess { applyFormatted(document, text, it, CodeFormat.edits(text, it)) }
                .onFailure { log.warning("${document.name} was saved as it stands, not formatted: ${formatter.reason(it)}") }
        }
        write(document)
    }

    /**
     * [save] from the document's own panel (Ctrl+S, its save button): formatted off the interface's thread, so it does
     * not wait (ktlint takes about half a second over a file it rewrites), then written. The work is the documents'
     * own, so it finishes when the panel goes (another tab brought forward meanwhile).
     */
    fun saveSoon(document: CodeDocument): kotlinx.coroutines.Deferred<Boolean>? {
        if (!document.dirty) return null
        val formatter = formatterOnSave(document) ?: return write(document, inBackground = true)
        val text = document.editor.text
        val revision = document.editor.revision
        return work.async {
            val formatted = formatter.formatOffThread(text, document.file, document.editor.indent)
            // Text typed meanwhile is formatted with the rest, as a save made now would.
            if (document.editor.revision != revision) return@async save(document).let { !document.dirty }
            formatted
                .onSuccess { (after, edits) -> applyFormatted(document, text, after, edits) }
                .onFailure { log.warning("${document.name} was saved as it stands, not formatted: ${formatter.reason(it)}") }
            write(document, inBackground = true)?.await() ?: !document.dirty
        }
    }

    private fun formatterOnSave(document: CodeDocument) = if (CodeFormat.onSave) CodeFormat.formatterFor(document.editor.language) else null

    /**
     * Writes [document]'s text to its file, as the file was written: its lines taken here, then joined, encoded, checked
     * against the file and written [inBackground] where asked, as saving by itself is, so a huge file's save does not
     * hold the interface; a text typed meanwhile stays unsaved. One kept by a [TextStore] is written here, as its store
     * asks. Writes of one document end in the order they began.
     */
    private fun write(document: CodeDocument, inBackground: Boolean = false): kotlinx.coroutines.Deferred<Boolean>? {
        // One never saved is written where the person chooses, as its host's Save as asks.
        if (!document.dirty || document.untitled) return null
        if (document.store != null) return writeToStore(document).let { null }
        val buffer = document.editor.buffer
        val lines = buffer.snapshot()
        val length = buffer.length
        val separator = buffer.lineSeparator
        val encoding = document.encoding
        val saved = document.savedText
        val file = document.file
        val save = document.beginSave()
        // Behind a write of it not yet ended, the file will hold what that one writes, not what is saved now.
        val behind = (writing[document] ?: 0) > 0
        writing.merge(document, 1, Int::plus)
        fun written(result: Written) {
            if (writing.merge(document, -1, Int::plus)?.let { it <= 0 } != false) {
                writing.remove(document)
                onDisk.remove(document)
            }
            when (result) {
                is Written.ChangedOnDisk -> log.warning("${document.path} changed on disk since it was opened, so it was not saved over; reopen it to see the change")
                is Written.Failed -> log.error("Could not save ${document.path}: ${result.failure.message}", result.failure)
                is Written.Done -> {
                    if (result.encoding != encoding) {
                        log.warning("${document.path} now holds characters ${encoding.label} cannot, so it is saved as UTF-8")
                        document.encoding = result.encoding
                    }
                    document.savedAs(result.saved, save)
                    // ktlint keeps what it read of an .editorconfig: one saved here is read again.
                    if (document.name == ".editorconfig") KotlinFormat.reloadEditorConfig(document.file)
                    log.info("Saved ${document.path}")
                }
            }
        }
        // Waited for here, behind any write begun before it, so the file ends with the newest text.
        if (!inBackground) return written(kotlinx.coroutines.runBlocking(writeThread) { writeFile(document, file, lines, length, separator, encoding, if (behind) onDisk[document] ?: saved else saved) }).let { null }
        return writes.async {
            val result = writeFile(document, file, lines, length, separator, encoding, if (behind) onDisk[document] ?: saved else saved)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Swing) { written(result) }
            result is Written.Done
        }
    }

    /** What writing a document's file came to. */
    private sealed interface Written {
        class Done(val saved: SavedText, val encoding: TextEncoding) : Written
        object ChangedOnDisk : Written
        class Failed(val failure: java.io.IOException) : Written
    }

    /**
     * Writes [lines] to [file] in [encoding] (UTF-8 where it cannot hold them), unless the file no longer holds [saved];
     * on any thread. Where the file is as it was when it held [saved] (its [Stamp]), it is not read again; the text is
     * encoded as it is written, line by line, with no copy of it made.
     */
    private fun writeFile(document: CodeDocument, file: Path, lines: List<String>, length: Int, separator: String, encoding: TextEncoding, saved: SavedText): Written {
        val used = if (encoding.charset == Charsets.UTF_8) encoding else encoding.charset.newEncoder().let { encoder ->
            if (lines.all { encoder.canEncode(it) } && (separator == "\n" || encoder.canEncode(separator))) encoding else TextEncoding.UTF_8
        }
        return try {
            // A file another program changed since it was read is left alone, its text here unsaved.
            if (!holds(file, saved, separator, encoding)) {
                val disk = decode(runCatching { file.readBytes() }.getOrNull() ?: ByteArray(0))
                if (disk != null && !saved.contentEquals(lines(disk.text))) return Written.ChangedOnDisk.also { onDisk[document] = saved }
            }
            writeWhole(file) { out -> used.write(out, lines, separator) }
            watched.computeIfPresent(document) { _, _ -> Stamp.of(file) }
            val written = SavedText(lines, length)
            onDisk[document] = written
            Written.Done(written, used)
        } catch (failure: java.io.IOException) {
            onDisk[document] = saved
            Written.Failed(failure)
        }
    }

    /**
     * Whether [file]'s bytes are [saved] as [encoding] and [separator] write it: read and compared as they are encoded,
     * a buffer at a time, with no copy of either made. Where they are not (another program changed it, or wrote it in
     * other line ends or another encoding), the caller decodes the file to tell.
     */
    private fun holds(file: Path, saved: SavedText, separator: String, encoding: TextEncoding): Boolean = try {
        Files.newInputStream(file).buffered(1 shl 16).use { disk ->
            val same = SameBytes(disk)
            encoding.write(same, saved.lines, separator)
            same.equal && disk.read() < 0
        }
    } catch (_: java.io.IOException) {
        false
    }

    /** An output that compares what is written to it with [disk], byte by byte, from where it stands. */
    private class SameBytes(private val disk: java.io.InputStream) : java.io.OutputStream() {
        var equal = true
            private set
        private val read = ByteArray(1 shl 16)

        override fun write(b: Int) {
            if (equal && disk.read() != (b and 0xFF)) equal = false
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (!equal) return
            var done = 0
            while (done < len) {
                val n = disk.readNBytes(read, 0, minOf(read.size, len - done))
                if (n <= 0 || !java.util.Arrays.equals(read, 0, n, b, off + done, off + done + n)) {
                    equal = false
                    return
                }
                done += n
            }
        }
    }

    /** Saves [document] through its store, on the interface's thread, as its store asks. */
    private fun writeToStore(document: CodeDocument) {
        val bytes = bytesOf(document)
        try {
            if (!document.store!!.save(document, bytes)) return
            document.savedNow()
            log.info("Saved ${document.path}")
        } catch (failure: java.io.IOException) {
            log.error("Could not save ${document.path}: ${failure.message}", failure)
        }
    }

    // The documents being written in the background, which the file watch leaves alone until they are; and where they are written, one at a time.
    private val writing = ConcurrentHashMap<CodeDocument, Int>()

    // What each document's file holds after the writes of it ended on the write thread, while more are still to end
    // ([writing]): what the next is checked against. Written on the write thread; let go on the interface's once none is left.
    private val onDisk = ConcurrentHashMap<CodeDocument, SavedText>()
    private val writeThread = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
    private val writes = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + writeThread)

    /** Formats [document] with its language's formatter (Reformat Code), off the interface's thread; text typed meanwhile wins. */
    fun reformat(document: CodeDocument): Job? {
        val formatter = CodeFormat.formatterFor(document.editor.language) ?: return null
        val text = document.editor.text
        val revision = document.editor.revision
        return work.launch {
            formatter.formatOffThread(text, document.file, document.editor.indent)
                .onSuccess { (after, edits) -> if (document.editor.revision == revision) applyFormatted(document, text, after, edits) }
                .onFailure { log.warning("${document.name} was not reformatted: ${formatter.reason(it)}") }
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
     * in the code editor, a place within the document is left to scrolling.
     */
    fun follow(document: CodeDocument, link: String) {
        if (link.startsWith("#")) return
        val web = Regex("""^(https?|mailto):""", RegexOption.IGNORE_CASE)
        if (web.containsMatchIn(link)) {
            val opened = runCatching { toolkit.shell.Outside.browse(java.net.URI(link)) }.getOrDefault(false)
            if (!opened) log.warning("Could not open $link")
            return
        }
        val target = runCatching { document.file.parent.resolve(java.net.URLDecoder.decode(link.substringBefore('#'), Charsets.UTF_8)).normalize() }.getOrNull()
        if (target == null || !Files.isRegularFile(target)) {
            log.warning("$link is not a file beside ${document.path}")
            return
        }
        if (openFile(target) == null) log.warning("${target.fileName} is not text, so it did not open in the code editor")
    }

    /** Lets go of [document], dropping any text it has unsaved, as its tab closes. */
    fun close(document: CodeDocument) {
        if (!documents.remove(document)) return
        idle.remove(document)?.cancel()
        if (front === document) front = null
        watched.remove(document)
        document.store?.closed(document)
    }

    /** When and how large a file was, as it is looked at for a change another program made. */
    internal data class Stamp(val modified: Long, val size: Long) {
        companion object {
            fun of(file: Path): Stamp = runCatching { Stamp(Files.getLastModifiedTime(file).toMillis(), Files.size(file)) }.getOrDefault(Stamp(-1, -1))
        }
    }

    /** The files open that are none of the project's assets, which the project does not watch, each as last seen. */
    private val watched = ConcurrentHashMap<CodeDocument, Stamp>()

    private val poller = Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "ditto-ide-file-watch").apply { isDaemon = true } }.also {
        it.scheduleWithFixedDelay(::poll, POLL_MILLIS, POLL_MILLIS, TimeUnit.MILLISECONDS)
    }

    /**
     * Off the interface's thread: each file open that changed on disk is read, and its document told on the interface's.
     * A file that would not read, or changed again while it was read, is looked at again next time; one grown too large
     * to open is let be.
     */
    private fun poll() {
        for ((document, stamp) in watched) {
            if (writing.containsKey(document)) continue
            try {
                val file = document.file
                val now = Stamp.of(file)
                if (now == stamp) continue
                if (now.size > MAX_BYTES) {
                    watched.replace(document, stamp, now)
                    continue
                }
                val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
                if (Stamp.of(file) != now) continue
                watched.replace(document, stamp, now)
                val read = decode(bytes) ?: continue
                java.awt.EventQueue.invokeLater { changedOnDisk(document, read, now) }
            } catch (failure: Exception) {
                log.error("Could not look at ${document.path} for changes on disk: ${failure.message}", failure)
            }
        }
    }

    /**
     * [document]'s file held [read] when it was as [stamp] says: it reads it where nothing here is unsaved; else its text
     * stays, unsaved. Where it was saved since, what was read is no longer what the file holds, and is let be.
     */
    private fun changedOnDisk(document: CodeDocument, read: DecodedText, stamp: Stamp) {
        if (document !in documents || watched[document] != stamp) return
        val clean = lines(read.text)
        if (document.savedText.contentEquals(clean)) return
        if (document.dirty && !document.editor.buffer.contentEquals(clean)) {
            log.warning("${document.path} changed on disk while it has unsaved changes here; they stay, and it will not be saved over")
            return
        }
        document.encoding = read.encoding
        document.editor.setText(read.text, EditKind.RELOAD)
        document.savedNow()
    }

    override fun close() {
        work.cancel()
        poller.shutdownNow()
    }

    companion object {
        /**
         * The largest file the code editor opens, coloured, folded and edited whole (JetBrains IDEs stop at 20 MB; VS Code
         * warns at 50 and shows plain text past 20): measured on 100 MB JSON, YAML, TOML and Markdown with no full
         * collection in the packaged 2 GB heap (docs/ide-performance.md).
         */
        const val MAX_BYTES = 100L shl 20

        /**
         * The largest table (CSV, TSV) it opens: a table is read in place, its records found by line, at about four
         * times its size in memory (100 MB measured at 407 MB).
         */
        const val MAX_TABLE_BYTES = 256L shl 20

        /** How often files open that are no assets are looked at for a change on disk. */
        const val POLL_MILLIS = 1000L

        /** [text] with its line breaks as the code editor holds them, `\n` alone. */
        fun lines(text: String): String = if ('\r' in text) text.replace("\r\n", "\n").replace('\r', '\n') else text

        /** Why [file] is too large to open (as "120 MB"), or null where it is not. */
        fun tooLarge(file: Path): String? {
            val size = runCatching { Files.size(file) }.getOrDefault(0L)
            val most = if (ditto.ide.table.DelimitedFormat.isTable(file.fileName.toString())) MAX_TABLE_BYTES else MAX_BYTES
            return if (size > most) "${size shr 20} MB, larger than the ${most shr 20} MB the code editor opens" else null
        }

        /** [file]'s text, where it is text and can be read. */
        fun decodeFile(file: Path): String? = runCatching { Files.readAllBytes(file) }.getOrNull()?.let { decode(it)?.text }

        /**
         * [bytes] as text, and how they were written: UTF-16 where they begin with its byte-order mark, else UTF-8 (a
         * leading mark noted), else ISO 8859-1, which reads any bytes and writes them back unchanged. Null where they
         * are not text: a NUL among the first 8 KiB.
         */
        fun decode(bytes: ByteArray): DecodedText? {
            val first = if (bytes.isNotEmpty()) bytes[0].toInt() and 0xFF else -1
            val second = if (bytes.size > 1) bytes[1].toInt() and 0xFF else -1
            if (first == 0xFF && second == 0xFE) return DecodedText(String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE), TextEncoding(Charsets.UTF_16LE, bom = true))
            if (first == 0xFE && second == 0xFF) return DecodedText(String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE), TextEncoding(Charsets.UTF_16BE, bom = true))
            for (i in 0 until minOf(bytes.size, 8192)) if (bytes[i] == 0.toByte()) return null
            val bom = bytes.size >= 3 && first == 0xEF && second == 0xBB && (bytes[2].toInt() and 0xFF) == 0xBF
            val start = if (bom) 3 else 0
            // Checked as UTF-8 first, then made by String's own decoder, the JDK's fastest (ASCII a block at a time):
            // a 100 MB file in about a fifth of the time the reporting CharsetDecoder took, the same text either way.
            return if (validUtf8(bytes, start)) DecodedText(String(bytes, start, bytes.size - start, Charsets.UTF_8), TextEncoding(Charsets.UTF_8, bom))
            else DecodedText(String(bytes, Charsets.ISO_8859_1), TextEncoding(Charsets.ISO_8859_1, bom = false))
        }

        /**
         * Whether [bytes] from [start] are well-formed UTF-8, as a decoder that reports errors reads it (RFC 3629): no
         * overlong forms, no surrogates, nothing past U+10FFFF, no sequence cut short.
         */
        fun validUtf8(bytes: ByteArray, start: Int = 0): Boolean {
            var i = start
            val n = bytes.size
            fun cont(at: Int) = at < n && (bytes[at].toInt() and 0xC0) == 0x80
            while (i < n) {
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

        /**
         * Writes [bytes] to [file] whole or not at all: to a file beside it first, then moved over it in one step
         * ([AtomicFiles.replace]), which succeeds even while another program reads the file. A link is written through
         * to the file it names, and stays a link; the file keeps who may read, write and run it, where the system keeps
         * that as POSIX permissions.
         */
        fun writeWhole(file: Path, bytes: ByteArray) = writeWhole(file) { it.write(bytes) }

        /** [file] made to hold what [write] writes, whole or not at all: written beside it, then put in its place. */
        fun writeWhole(file: Path, write: (java.io.OutputStream) -> Unit) {
            val target = if (Files.isSymbolicLink(file)) file.toRealPath() else file.toAbsolutePath()
            val temp = Files.createTempFile(target.parent, ".${target.name}.", ".saving")
            try {
                java.io.BufferedOutputStream(Files.newOutputStream(temp), 1 shl 16).use(write)
                if (target.fileSystem.supportedFileAttributeViews().contains("posix") && Files.exists(target)) {
                    Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target))
                }
                AtomicFiles.replace(temp, target)
            } finally {
                Files.deleteIfExists(temp)
            }
        }
    }
}

/**
 * A text file open: its code, and where the caret is. Its tab names it and marks it unsaved, and Ctrl+S saves it, so
 * no bar above it says so again; Markdown alone has one, for how it shows: as written, live or rendered.
 */
@Composable
fun CodeDocumentPanel(documents: CodeDocuments, document: CodeDocument, modifier: Modifier = Modifier) {
    val editor = document.editor
    val focus = remember(document) { FocusRequester() }
    LaunchedEffect(document) { OpenTrail.step("panel shown as ${document.markdownMode.name.lowercase()}", document.file.name) }
    // Brought forward to take the keys, its view takes them, once its focus node is made (CodeView, MarkdownLive).
    // Its count read whether it takes them or not, so a later call to take them ([CodeDocument.takeKeyboard]) is seen.
    val reveals = document.reveals
    val takeKeys = if (document.takesKeys) reveals else 0
    // Saved by itself where it goes so: as the window loses the keyboard, and as the tab goes (another comes forward).
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) { if (!windowFocused) documents.autoSaveAllSoon() }
    DisposableEffect(document) { onDispose { documents.autoSave(document, inBackground = true) } }
    Column(modifier.background(Theme.colors.panel).onFocusChanged {
        if (it.hasFocus) documents.focused(document) else {
            document.bar.altHeld = false
            documents.autoSave(document, inBackground = true)
        }
    }) {
        if (editor.language === MarkdownLanguage) Row(
            Modifier.fillMaxWidth().height(DOCUMENT_TOOLBAR_HEIGHT).background(Theme.colors.window).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LabelledIconButton(Icons.Code, "Source".loc, "Edit the Markdown as it is written".loc, selected = document.markdownMode == MarkdownMode.SOURCE) { document.markdownMode = MarkdownMode.SOURCE }
            LabelledIconButton(Icons.Font, "Live".loc, "Edit it as it reads: rendered, its markup showing only where the caret is".loc, selected = document.markdownMode == MarkdownMode.LIVE) { document.markdownMode = MarkdownMode.LIVE }
            LabelledIconButton(Icons.Eye, "Preview".loc, "See it rendered, as VS Code's preview renders it".loc, selected = document.markdownMode == MarkdownMode.PREVIEW) { document.markdownMode = MarkdownMode.PREVIEW }
        }
        val table = document.table
        val tableWork = rememberCoroutineScope()
        if (table != null) Row(
            Modifier.fillMaxWidth().height(DOCUMENT_TOOLBAR_HEIGHT).background(Theme.colors.window).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LabelledIconButton(Icons.Grid, "Table".loc, "See and edit it as a table of cells".loc, selected = document.tableShown) {
                if (!document.tableShown) {
                    table.followCaret()
                    document.tableShown = true
                    document.takeKeyboard()
                }
            }
            LabelledIconButton(Icons.Code, "Source".loc, "Edit it as it is written".loc, selected = !document.tableShown) {
                if (document.tableShown) {
                    table.stopEditing(commit = true)
                    table.placeCaret()
                    document.tableShown = false
                    document.takeKeyboard()
                }
            }
            if (document.tableShown) {
                Spacer(Modifier.width(12.dp))
                IconButton(Icons.Search, "Find and replace in the cells (Ctrl+F, Ctrl+R)".loc, selected = table.findShown) { table.showFind(!table.findShown) }
                IconButton(Icons.Filter, "Filter the rows by their columns' values".loc, selected = table.filtering) {
                    table.filtering = !table.filtering
                    if (!table.filtering) table.filters.clear()
                }
                Spacer(Modifier.width(8.dp))
                toolkit.ui.Checkbox(table.header, { table.header = it })
                Spacer(Modifier.width(6.dp))
                Label("First row names the columns".loc, Modifier.clickable { table.header = !table.header }, style = Theme.type.small, color = Theme.colors.textSecondary)
                Spacer(Modifier.width(12.dp))
                IconButton(Icons.Plus, "Add a row below (Alt+Insert)".loc, enabled = !editor.readOnly) { table.addRow(); focus.requestFocus() }
                IconButton(Icons.Trash, "Delete the selected rows (Ctrl+Delete)".loc, enabled = !editor.readOnly) { table.deleteRows(); focus.requestFocus() }
                toolkit.ui.MenuButton(Icons.Grid, "Columns".loc, "Add or delete columns".loc) {
                    listOf(
                        toolkit.ui.MenuItem("Add a column to the right".loc, shortcut = "Alt+Shift+Insert", enabled = !editor.readOnly) { tableWork.launch { table.addColumn() }; focus.requestFocus() },
                        toolkit.ui.MenuItem("Delete the selected columns".loc, shortcut = "Ctrl+Shift+Delete", enabled = !editor.readOnly) { tableWork.launch { table.deleteColumns() }; focus.requestFocus() },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            toolkit.ui.MenuButton(Icons.Settings, table.format.name, "How the values are separated".loc) {
                DelimitedFormat.CHOICES.map { (format, name) -> toolkit.ui.MenuItem(name, checked = table.format == format) { table.chooseFormat(format) } }
            }
        }
        CodeThemes.ensureLoaded()
        // The formatter made ready while the file is read, where saving formats it.
        if (CodeFormat.onSave) CodeFormat.formatterFor(editor.language)?.let { LaunchedEffect(Unit) { it.warm() } }
        // Alt held shows the selection bar's keys on its buttons; read from the keys that reach the text, and let go of with the keyboard.
        if (editor.language === MarkdownLanguage) DisposableEffect(document) { onDispose { document.bar.altHeld = false } }
        val onKey: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { event ->
            if (editor.language === MarkdownLanguage) document.bar.altHeld = event.isAltPressed
            val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
            val awt = awtKeyOf(event)
            // Reformat Code as IntelliJ binds it: Ctrl+Alt+L, Cmd+Option+L; not AltGr+L, which types on some keyboards.
            val altGraph = (event.nativeKeyEvent as? java.awt.event.KeyEvent)?.isAltGraphDown == true
            val reformat = (event.isCtrlPressed || event.isMetaPressed) && event.isAltPressed && !event.isShiftPressed && !altGraph
            // A Markdown tab's formatting keys come first, as the keys page has them.
            if (event.type == KeyEventType.KeyDown && awt != null && documents.host.keys?.press(document, awt) == true) {
                true
            } else if (event.type == KeyEventType.KeyDown && control && !event.isShiftPressed && event.key == Key.S && !document.untitled) {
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
        val kotlin = editor.language === KotlinLanguage
        val rust = editor.language === ditto.ide.code.languages.RustLanguage
        val toml = editor.language === ditto.ide.code.languages.TomlLanguage
        // A Gradle version catalog: its references resolve, complete and are found, as IntelliJ's Gradle plugin has them.
        val catalog = toml && ditto.ide.toml.TomlCatalog.isCatalog(document.file.fileName.toString())
        // The compiler's errors and warnings in Kotlin, from the last analysis.
        // Kept on the document, where its structure view reads them; they go with its view, as they always have.
        var problems by document::problems
        DisposableEffect(document) { onDispose { document.problems = ditto.ide.code.Anchored.none() } }
        // The parameters' names to draw before arguments, from the last analysis.
        var hints by remember(document) { mutableStateOf(ditto.ide.code.Anchored.none<ditto.ide.code.CodeHint>()) }
        // How many usages each declaration has, said above it, from the last count.
        var visions by remember(document) { mutableStateOf(ditto.ide.code.Anchored.none<ditto.ide.code.CodeVision>()) }
        // They move with the text as it is edited, until the next analysis gives them again: those near each edit one
        // by one, those after it together, so a key costs the same however many there are.
        if (kotlin || rust || toml || editor.language === ditto.ide.code.languages.JsonLanguage) DisposableEffect(editor) {
            val listening = editor.buffer.listen { change ->
                problems.edited(change)
                hints.edited(change)
                // A declaration whose name went with the edit goes with it.
                visions.edited(change) { _, _, target -> change.removedLength > 0 && change.start < target && change.oldEnd > target }
            }
            onDispose { listening.close() }
        }
        // Keyed on the file as well, so a file moved while open is analysed under its new path.
        if (kotlin) LaunchedEffect(editor, document.file) {
            var reported: String? = null
            KotlinColouring.follow(editor, document.file, documents.sourceDirectory, open = documents::openKotlin, problems = { found ->
                // A library's source is read against the library itself, whose own declarations it then repeats: what
                // the compiler says of it there is not about the library.
                if (document.readOnly) return@follow
                val length = editor.buffer.offsetOf(editor.buffer.end)
                problems = ditto.ide.code.anchoredMarks(found.map { CodeMark(editor.buffer.placeOf(it.start.coerceIn(0, length)), editor.buffer.placeOf(it.end.coerceIn(0, length)), it.error, it.message, key = it.key) })
                document.hasErrors = found.any { it.error }
            }, hints = { found ->
                if (document.readOnly) return@follow
                val length = editor.buffer.offsetOf(editor.buffer.end)
                hints = ditto.ide.code.anchoredHints(found.map { ditto.ide.code.CodeHint(editor.buffer.placeOf(it.offset.coerceIn(0, length)), it.text) })
            }, failed = { failure ->
                // Logged once per distinct failure message, not at each pause in typing.
                val said = "${failure::class.simpleName}: ${failure.message}"
                if (said != reported) documents.log.warning("Kotlin colouring of ${document.name} failed ($said); its colours stay as they were")
                reported = said
            })
        }
        // TOML's, JSON's and YAML's problems, read again a moment after the text stops changing, as the fold regions are, away
        // from the interface's thread: the lines read where they lie, the pass stopped once the text changes again.
        val json = editor.language === ditto.ide.code.languages.JsonLanguage
        val checks: (suspend (ditto.ide.code.LinesText) -> List<TextProblem>)? = when {
            toml -> { text ->
                val schemas = ditto.ide.toml.TomlSchemas.of(documents.host.root)
                val syntax = ditto.ide.toml.TomlSyntax.read(text)
                val tables = ditto.ide.toml.TomlTables.of(syntax)
                // Its schema read (from the web the first time, as Taplo reads it) on the IO threads, a download
                // stopped once the text changes again.
                val schema = kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) { schemas.problems(syntax, tables, document.file) }
                ditto.ide.toml.TomlChecks.problems(syntax, tables, catalog, schema).map { TextProblem(it.start, it.end, it.error, it.message) }
            }
            json -> { text ->
                val comments = ditto.ide.code.languages.JsonChecks.allowsComments(document.file.toString())
                ditto.ide.code.languages.JsonChecks.problems(text.toString(), comments).map { TextProblem(it.start, it.end, it.error, it.message) }
            }
            editor.language === ditto.ide.code.languages.YamlLanguage -> { text ->
                ditto.ide.yaml.YamlChecks.problems(text.toString()).map { TextProblem(it.start, it.end, it.error, it.message) }
            }
            else -> null
        }
        val checkMemory = when {
            toml -> ditto.ide.code.CheckMemory.TOML
            json -> ditto.ide.code.CheckMemory.JSON
            else -> ditto.ide.code.CheckMemory.YAML
        }
        if (checks != null) LaunchedEffect(editor, document.file) {
            try {
                var first = true
                snapshotFlow { editor.revision }.collectLatest { revision ->
                    if (!first) delay(ditto.ide.code.CodeViewState.FOLD_PAUSE_MILLIS)
                    first = false
                    val lines = editor.buffer.snapshot()
                    val length = editor.buffer.length
                    if (!ditto.ide.code.CheckMemory.fits(length, checkMemory)) {
                        problems = ditto.ide.code.Anchored.none()
                        document.hasErrors = false
                        return@collectLatest
                    }
                    val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        checks(ditto.ide.code.LinesText(lines, length, coroutineContext[Job]))
                    }
                    if (editor.revision != revision) return@collectLatest
                    val buffer = editor.buffer
                    problems = ditto.ide.code.anchoredMarks(found.map { CodeMark(buffer.placeOf(it.start.coerceIn(0, length)), buffer.placeOf(it.end.coerceIn(0, length)), it.error, it.message) })
                    document.hasErrors = found.any { it.error }
                }
            } finally {
                // No longer the language checked (its language changed), its marks go.
                problems = ditto.ide.code.Anchored.none()
                document.hasErrors = false
            }
        }
        // The usages of the file's declarations across the module, counted once the text and its colours have settled
        // ([KotlinColouring.usageCounts]), as IntelliJ's code vision counts them: off the interface's thread, giving way
        // to colouring, the counts given last kept in place meanwhile.
        if (kotlin && !document.readOnly) LaunchedEffect(editor, document.file) {
            snapshotFlow { editor.revision to KotlinColouring.analysed }.collectLatest { (revision, _) ->
                delay(KotlinColouring.PAUSE_MILLIS)
                val text = editor.text
                val counted = try {
                    KotlinColouring.usageCounts(document.file, text, documents.sourceDirectory, documents.openKotlin())
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    documents.log.warning("Counting the usages in ${document.name} failed (${failure::class.simpleName}: ${failure.message})")
                    null
                } ?: return@collectLatest
                if (editor.revision != revision) return@collectLatest
                val length = editor.buffer.offsetOf(editor.buffer.end)
                visions = ditto.ide.code.anchoredVisions(counted.map { declaration ->
                    ditto.ide.code.CodeVision(
                        editor.buffer.placeOf(declaration.start.coerceIn(0, length)), usagesText(declaration.count),
                        editor.buffer.placeOf(declaration.name.coerceIn(0, length)),
                    )
                })
            }
        }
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
            if (toolkit.ui.spell.SpellChecking.enabled) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                toolkit.ui.spell.SpellChecking.learnProject(documents.host.root, runCatching { ditto.ide.code.kotlin.KotlinColouring.classpath() }.getOrDefault(emptyList()))
            }
        }
        // The words misspelled stand only while the text is as it was checked, so the marks with them are made only then.
        val misspelled = spelling.marks()
        val marks = remember(problems, misspelled) { if (misspelled.isEmpty()) problems else ditto.ide.code.anchoredMarks(problems.toList() + misspelled) }
        // The uses of the name at the caret, read and written, from the last analysis of the text as it is, with a tick
        // for each on the scrollbar.
        var stripes by remember(document) { mutableStateOf(emptyList<ditto.ide.code.CodeStripe>()) }
        val scope = rememberCoroutineScope()
        val completion = if (kotlin) remember(document) { KotlinCompletion(editor, document, documents, scope) } else null
        if (completion != null) LaunchedEffect(completion) { completion.follow() }
        // Rust, as rust-analyzer analyses it: its problems as it publishes them, completion, hover and go to definition.
        val rustCompletion = if (rust) remember(document) { RustCompletion(editor, document, scope) } else null
        if (rustCompletion != null) LaunchedEffect(rustCompletion) { rustCompletion.follow() }
        if (rust) LaunchedEffect(editor, document.file) {
            val file = document.file.toAbsolutePath().normalize()
            var said: String? = null
            // A server that stops is started again, and the document opened on it again, with its text as it is then.
            while (true) {
                val server = ditto.ide.code.rust.RustAnalyzer.start(file) ?: return@LaunchedEffect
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
                                    problems = ditto.ide.code.anchoredMarks(found.map { CodeMark(buffer.clamp(it.start), buffer.clamp(it.end), it.error, it.message) })
                                    document.hasErrors = found.any { it.error }
                                }
                            }
                            server.ended()
                            saving.cancel()
                            showing.cancel()
                        }
                    } finally {
                        listening.close()
                        server.closed(file)
                        problems = ditto.ide.code.Anchored.none()
                        document.hasErrors = false
                    }
                }
                val why = server.ended()
                if (why != said) documents.log.warning("Rust analysis of ${document.name} is off: $why")
                said = why
                delay(ditto.ide.code.rust.RustAnalyzer.RETRY_MILLIS)
            }
        }
        // Slang's problems, as slangd (shipped with dittoCODE) publishes them for the project, as VS Code's Slang extension shows them.
        if (editor.language === ditto.ide.code.languages.SlangLanguage) LaunchedEffect(editor, document.file) {
            val file = document.file.toAbsolutePath().normalize()
            var said: String? = null
            // A server that stops is started again, and the shader opened on it again, with its text as it is then.
            while (true) {
                val server = ditto.ide.code.slang.Slangd.start(documents.host.root) ?: return@LaunchedEffect
                if (server.started()) {
                    server.opened(file, editor.text)
                    val listening = editor.buffer.listen { change -> server.changed(file, change) }
                    try {
                        coroutineScope {
                            val showing = launch {
                                server.problems(file).collect { found ->
                                    val buffer = editor.buffer
                                    problems = ditto.ide.code.anchoredMarks(found.map { CodeMark(buffer.clamp(it.start), buffer.clamp(it.end), it.error, it.message) })
                                    document.hasErrors = found.any { it.error }
                                }
                            }
                            server.ended()
                            showing.cancel()
                        }
                    } finally {
                        listening.close()
                        server.closed(file)
                        problems = ditto.ide.code.Anchored.none()
                        document.hasErrors = false
                    }
                }
                val why = server.ended()
                if (why != said) documents.log.warning("Slang checks of ${document.name} are off: $why")
                said = why
                delay(ditto.ide.code.slang.Slangd.RETRY_MILLIS)
            }
        }
        // TOML: a version catalog's names, or the keys and values of the file's JSON Schema, from schemas read already.
        val tomlCompletion = if (toml) remember(document) {
            val schemas = ditto.ide.toml.TomlSchemas.of(documents.host.root)
            TomlCompletion(editor) { text, offset ->
                if (catalog) TomlCompletion.catalog(text, offset) else TomlCompletion.schema(schemas.offers(text, offset, document.file))
            }
        } else null
        if (tomlCompletion != null) LaunchedEffect(tomlCompletion) { tomlCompletion.follow() }
        // Slang: its names and its imported modules', completed and gone to as the shader's own index reads them.
        val slang = editor.language === ditto.ide.code.languages.SlangLanguage
        // YAML: an alias's anchor, completed after `*` and gone to, as IntelliJ's YAML has them.
        val yaml = editor.language === ditto.ide.code.languages.YamlLanguage
        val wordCompletion = when {
            slang -> remember(document) { WordCompletion.slang(editor, documents.slang::inCommentOrString) { documents.slang.visible(document.file.toAbsolutePath().normalize(), editor.text) } }
            yaml -> remember(document) { WordCompletion.yamlAliases(editor) }
            else -> null
        }
        if (wordCompletion != null) LaunchedEffect(wordCompletion) { wordCompletion.follow() }
        val rename = if (kotlin) remember(document) { KotlinRename(editor, document, documents, scope) } else null
        val introduce = if (kotlin) remember(document) { KotlinIntroduceVariableUi(editor, document, documents, scope) } else null
        if (introduce != null) {
            LaunchedEffect(introduce) { introduce.follow() }
            // The tab going ends it: the name kept as it stands, the carets no longer followed.
            DisposableEffect(introduce) { onDispose { introduce.finish() } }
        }
        val extract = if (kotlin) remember(document) { KotlinExtractFunctionUi(editor, document, documents, scope) } else null
        if (extract != null) {
            LaunchedEffect(extract) { extract.follow() }
            DisposableEffect(extract) { onDispose { extract.finish() } }
        }
        val inline = if (kotlin) remember(document) { KotlinInlineUi(editor, document, documents, scope) } else null
        if (inline != null) {
            LaunchedEffect(inline) { inline.follow() }
            DisposableEffect(inline) { onDispose { inline.finish() } }
        }
        if (kotlin) LaunchedEffect(editor) {
            snapshotFlow { Triple(editor.primary, editor.revision, KotlinColouring.analysed) to (CodeThemes.current to editor.colouredByKeys) to (introduce?.choice != null || extract?.choice != null || inline?.choice != null) }.collectLatest { (state, listing) ->
                val (at, theme) = state
                val (primary, revision, _) = at
                // A list of what to introduce marks what its item stands for there meanwhile; its closing marks the uses again.
                if (listing) return@collectLatest
                if (!theme.second || !primary.empty) {
                    editor.markOver(emptyMap())
                    stripes = emptyList()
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
                if (editor.revision != revision || introduce?.choice != null || extract?.choice != null || inline?.choice != null) return@collectLatest
                editor.markOver(ditto.ide.code.kotlin.KotlinOccurrences.byLine(found, editor.buffer::placeOf))
                stripes = found.map { use -> ditto.ide.code.CodeStripe(editor.buffer.placeOf(use.start).line, ditto.ide.code.kotlin.KotlinOccurrences.keyOf(use)) }
            }
        }
        val intentions = if (kotlin) remember(document) { KotlinIntentionsUi(editor, document, documents, scope) { completion?.open != null || rename?.renaming != null || introduce?.active == true || extract?.active == true || inline?.active == true } } else null
        if (intentions != null) LaunchedEffect(intentions) { intentions.follow() }
        introduce?.busy = { completion?.open != null || rename?.renaming != null || intentions?.open != null || extract?.active == true || inline?.active == true }
        extract?.busy = { completion?.open != null || rename?.renaming != null || intentions?.open != null || introduce?.active == true || inline?.active == true }
        inline?.busy = { completion?.open != null || rename?.renaming != null || intentions?.open != null || introduce?.active == true || extract?.active == true }
        if (rename != null) LaunchedEffect(rename) { rename.follow() }
        /** Goes to where the Rust name at [place] is declared, as rust-analyzer finds it: here, in another file, or in a crate's source. */
        fun goToRustDefinition(place: Place) {
            val from = documents.navigation.here()
            val revision = editor.revision
            scope.launch {
                val server = ditto.ide.code.rust.RustAnalyzer.running(document.file) ?: return@launch
                val found = server.definition(document.file.toAbsolutePath().normalize(), place) ?: return@launch
                if (editor.revision != revision) return@launch
                ditto.ide.code.rust.RustAnalyzer.lend(found.file, server)
                val target = if (found.file == document.file.toAbsolutePath().normalize()) document else documents.openFile(found.file) ?: return@launch
                target.editor.selectOne(target.editor.buffer.clamp(found.place))
                target.editor.reveal(centre = true)
                documents.navigation.jumped(from)
            }
        }
        /** Goes to where the Kotlin name at [place] was declared: here, or in the module's file that declares it. */
        fun goToDefinition(place: Place) {
            val from = documents.navigation.here()
            val text = editor.text
            val offset = editor.buffer.offsetOf(place)
            val revision = editor.revision
            scope.launch {
                val found = runCatching { KotlinColouring.definition(editor, document.file, text, offset, documents.sourceDirectory, documents.openKotlin()) }.getOrNull() ?: return@launch
                // Text typed meanwhile moved what was found: the place is no longer known.
                if (editor.revision != revision) return@launch
                val target = if (found.file == document.file.toAbsolutePath().normalize()) document else documents.openFile(found.file) ?: return@launch
                val at = target.editor.buffer.placeOf(found.offset.coerceIn(0, target.editor.buffer.offsetOf(target.editor.buffer.end)))
                target.editor.selectOne(at)
                target.editor.reveal(centre = true)
                documents.navigation.jumped(from)
            }
        }
        /**
         * Lists the uses of the Kotlin name at [place] across the module (Find Usages); a hint says where there are none.
         * [exact]: of the declaration alone, as its usages are counted, not with its overrides.
         */
        fun findUsages(place: Place, exact: Boolean = false) {
            val text = editor.text
            val offset = editor.buffer.offsetOf(place)
            val revision = editor.revision
            scope.launch {
                val open = documents.openKotlin()
                val uses = try {
                    KotlinColouring.uses(document.file, text, offset, documents.sourceDirectory, open, exact, conventions = true)
                } catch (failure: kotlinx.coroutines.CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    documents.log.error("Finding the usages in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                    return@launch
                }
                // Text typed meanwhile moved what was found.
                if (editor.revision != revision) return@launch
                if (uses == null || !documents.usages.show(uses)) {
                    editor.hint = if (uses == null) "Nothing here to find the usages of" else "No usages of ${uses.name} found in the project"
                }
            }
        }
        /** The catalog read as the text stands, and the offset of [place] in it. */
        fun catalogAt(place: Place): Pair<ditto.ide.toml.TomlCatalog, Int> =
            ditto.ide.toml.TomlCatalog.read(ditto.ide.toml.TomlTables.of(ditto.ide.toml.TomlSyntax.read(editor.text))) to editor.buffer.offsetOf(place)
        /** Goes to the alias the reference at [place] names, as IntelliJ goes from a `version.ref` to its version. */
        fun goToCatalogDefinition(place: Place) {
            val (read, offset) = catalogAt(place)
            val key = read.definitionAt(offset) ?: return
            val from = documents.navigation.here()
            editor.selectOne(editor.buffer.placeOf(key.start))
            editor.reveal(centre = true)
            documents.navigation.jumped(from)
        }
        /** The declaration of the Slang name at [place]: in the shader, or in a module it imports. */
        fun slangDefinition(place: Place): SlangSymbol? {
            val text = editor.text
            return SlangCompletions.definition(text, editor.buffer.offsetOf(place), documents.slang.visible(document.file.toAbsolutePath().normalize(), text))
        }
        /** Goes to where the Slang name at [place] is declared: here, or in the module that declares it. */
        fun goToSlangDefinition(place: Place) {
            val found = slangDefinition(place) ?: return
            val from = documents.navigation.here()
            val target = found.file?.let { if (it == document.file.toAbsolutePath().normalize()) document else documents.openFile(it) ?: return } ?: document
            target.editor.selectOne(target.editor.buffer.placeOf(found.at.coerceIn(0, target.editor.buffer.length)))
            target.editor.reveal(centre = true)
            documents.navigation.jumped(from)
        }
        /** Goes to the anchor the YAML alias at [place] names. */
        fun goToYamlAnchor(place: Place) {
            val anchor = ditto.ide.yaml.YamlAnchors.definitionAt(editor.text, editor.buffer.offsetOf(place)) ?: return
            val from = documents.navigation.here()
            editor.selectOne(editor.buffer.placeOf(anchor.start))
            editor.reveal(centre = true)
            documents.navigation.jumped(from)
        }
        /** Lists the references to the catalog's alias at [place] (Find Usages); a hint says where there are none. */
        fun findCatalogUsages(place: Place) {
            val (read, offset) = catalogAt(place)
            val (section, alias) = read.aliasAt(offset) ?: run { editor.hint = "Nothing here to find the usages of"; return }
            val key = read.aliases(section)[alias]
            val file = document.file.toAbsolutePath().normalize()
            val ranges = listOfNotNull(key?.let { it.start until it.end }) + read.usages(section, alias).map { it.start + 1 until it.end - 1 }
            val uses = KotlinColouring.Uses(alias, mapOf(file to ranges), mapOf(file to setOfNotNull(key?.start)), mapOf(file to editor.text))
            if (!documents.usages.show(uses)) editor.hint = "No usages of $alias found in this catalog"
        }
        val markdown = if (editor.language === MarkdownLanguage) document.markdownMode else MarkdownMode.SOURCE
        val find = remember(document) { FindState(editor) }
        val searchable = markdown == MarkdownMode.SOURCE && !(table != null && document.tableShown)
        androidx.compose.runtime.SideEffect {
            editor.keymapCommands = documents.host.keys?.keymapCommands.orEmpty()
            find.keys = documents.host.keys?.let { keys -> { id, event -> event.awtEventOrNull?.let { keys.runsCode(id, it) } == true } }
            document.commands = CodeCommands(
                goToDefinition = if (kotlin) ::goToDefinition else if (rust) ::goToRustDefinition else if (catalog) ::goToCatalogDefinition else if (slang) ::goToSlangDefinition else if (yaml) ::goToYamlAnchor else null, rename = rename?.let { r -> { introduce?.finish(); extract?.finish(); inline?.finish(); r.start() } }, findUsages = if (kotlin) { place -> findUsages(place) } else if (catalog) ::findCatalogUsages else null,
                introduceVariable = introduce?.let { i -> { i.start() } }, extractFunction = extract?.let { e -> { e.start() } }, inline = inline?.let { i -> { i.start() } },
                find = if (searchable) find::open else null, findStep = if (searchable) find::step else null,
                findInFiles = { documents.projectFind.open(editor.primary.takeIf { !it.empty }?.let(editor::selected)) },
                complete = completion?.let { c -> { c.offer(asked = true) } } ?: rustCompletion?.let { c -> { c.offer(asked = true) } }
                    ?: tomlCompletion?.let { c -> { c.offer() } } ?: wordCompletion?.let { c -> { c.offer() } },
                showIntentions = intentions?.let { i -> { i.show() } }, intentionsUsable = { intentions?.usable == true },
                findShown = { find.visible },
            )
        }
        val tableShown = table != null && document.tableShown
        if (markdown == MarkdownMode.SOURCE && !tableShown) FindBar(find, editor) { focus.requestFocus() }
        if (tableShown) ditto.ide.table.TableFindBar(table!!) { focus.requestFocus() }
        ProjectFindPopup(documents.projectFind)
        FindUsagesPopup(documents.usages)
        if (tableShown) ditto.ide.table.TableView(table!!, CodeThemes.current, Modifier.weight(1f), focusRequester = focus, takeKeys = takeKeys) { event ->
            // Saving is the document's; every other key is the table's, the text's own keys being for its source.
            val control = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed
            if (event.type == KeyEventType.KeyDown && control && !event.isShiftPressed && event.key == Key.S && !document.untitled) {
                documents.saveSoon(document)
                true
            } else {
                false
            }
        }
        else when (markdown) {
            MarkdownMode.PREVIEW -> {
                // Read the revision so external changes re-render.
                editor.revision
                MarkdownView(editor.text, CodeThemes.current, Modifier.weight(1f), base = document.file.parent) { link -> documents.follow(document, link) }
            }
            MarkdownMode.LIVE -> MarkdownLive(
                editor, CodeThemes.current, Modifier.weight(1f), base = document.file.parent, onLink = { link -> documents.follow(document, link) },
                focusRequester = focus, takeKeys = takeKeys, onKey = onKey, spelling = spelling, onContextMenu = spellMenu::request,
                overlay = { layout -> ditto.ide.markdown.MarkdownSelectionBar(editor, layout, focus, document.bar, { documents.host.keys?.ofBar(document, it) }) { documents.host.keys?.of(document, it) } },
            )
            MarkdownMode.SOURCE -> CodeView(
                editor, CodeThemes.current, Modifier.weight(1f), marks = marks, hints = hints, stripes = stripes,
                visions = if (kotlin) visions else ditto.ide.code.Anchored.none(), onVision = { vision -> findUsages(vision.target, exact = true) },
                bulb = intentions?.bulb, onBulb = { intentions?.show() }, onBlur = { intentions?.close() }, focusRequester = focus, takeKeys = takeKeys,
                onKey = { event -> rustCompletion?.key(event) == true || tomlCompletion?.key(event) == true || wordCompletion?.key(event) == true || introduce?.key(event) == true || extract?.key(event) == true || inline?.key(event) == true || intentions?.key(event) == true || completion?.key(event) == true || rename?.key(event) == true || find.escapeKey(event) || onKey(event) || find.editorKey(event) || documents.projectFind.editorKey(event, editor) },
                onTyped = { typed -> intentions?.close(); completion?.typed(typed); rustCompletion?.typed(typed); tomlCompletion?.typed(typed); wordCompletion?.typed(typed) },
                onGoTo = if (kotlin) { place -> completion?.close(); goToDefinition(place) }
                else if (rust) { place -> rustCompletion?.close(); goToRustDefinition(place) }
                else if (catalog) { place -> tomlCompletion?.close(); goToCatalogDefinition(place) }
                else if (slang) { place -> wordCompletion?.close(); goToSlangDefinition(place) }
                else if (yaml) { place -> wordCompletion?.close(); goToYamlAnchor(place) }
                else if (editor.language === MarkdownLanguage) { place -> ditto.ide.code.MarkdownLinks.destinationAt(editor.buffer.line(place.line), place.column)?.let { documents.follow(document, it) } }
                else null,
                documentation = if (kotlin) { place -> KotlinColouring.documentation(editor, editor.text, editor.buffer.offsetOf(place)) }
                else if (rust) { place -> ditto.ide.code.rust.RustAnalyzer.running(document.file)?.hover(document.file.toAbsolutePath().normalize(), place) }
                else if (toml && !catalog) { place ->
                    // Read off the interface's thread from a snapshot of the lines, as completion reads.
                    val lines = editor.buffer.snapshot()
                    val length = editor.buffer.length
                    val offset = editor.buffer.offsetOf(place)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        ditto.ide.toml.TomlSchemas.of(documents.host.root).hover(ditto.ide.code.LinesText(lines, length, coroutineContext[kotlinx.coroutines.Job]), offset, document.file)
                    }
                }
                else null,
                linkable = if (kotlin) { place -> KotlinColouring.hasDefinition(editor, document.file, editor.text, editor.buffer.offsetOf(place)) }
                else if (rust) { place -> ditto.ide.code.rust.RustAnalyzer.running(document.file)?.definition(document.file.toAbsolutePath().normalize(), place) != null }
                else if (catalog) { place -> catalogAt(place).let { (read, offset) -> read.definitionAt(offset) != null } }
                else if (slang) { place -> slangDefinition(place) != null }
                else if (yaml) { place -> ditto.ide.yaml.YamlAnchors.definitionAt(editor.text, editor.buffer.offsetOf(place)) != null }
                else null,
                linkAt = if (editor.language === MarkdownLanguage) { place -> ditto.ide.code.MarkdownLinks.rangeAt(editor.buffer.line(place.line), place.column)?.let { Place(place.line, it.first) to Place(place.line, it.last + 1) } }
                // A reference's name underlined whole under Ctrl, as IntelliJ underlines a version.ref.
                else if (catalog) { place -> catalogAt(place).let { (read, offset) -> read.referenceAt(offset)?.takeIf { read.definitionAt(offset) != null }?.let { editor.buffer.placeOf(it.start + 1) to editor.buffer.placeOf(it.end - 1) } } }
                // An alias's name underlined whole, its `*` left out.
                else if (yaml) { place -> ditto.ide.yaml.YamlAnchors.aliasRange(editor.text, editor.buffer.offsetOf(place))?.let { editor.buffer.placeOf(it.first) to editor.buffer.placeOf(it.last + 1) } }
                else null,
                onContextMenu = spellMenu::request,
            ) { layout ->
                completion?.Popup(layout)
                rustCompletion?.Popup(layout)
                tomlCompletion?.Popup(layout)
                wordCompletion?.Popup(layout)
                intentions?.Popup(layout)
                introduce?.Popup(layout)
                extract?.Popup(layout)
                inline?.Popup(layout)
                if (markdown == MarkdownMode.SOURCE && editor.language === MarkdownLanguage) ditto.ide.markdown.MarkdownSelectionBar(editor, layout, focus, document.bar, { documents.host.keys?.ofBar(document, it) }) { documents.host.keys?.of(document, it) }
            }
        }
        val caret = editor.primary.caret
        Row(Modifier.fillMaxWidth().height(24.dp).background(Theme.colors.header).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (tableShown) ditto.ide.table.TableStatus(table!!)
            else Label("Ln {line}, Col {column}".loc("line" to caret.line + 1, "column" to caret.column + 1), style = Theme.type.small, color = Theme.colors.textSecondary)
            rename?.renaming?.let { renaming ->
                Spacer(Modifier.width(10.dp))
                val others = renaming.elsewhere.size
                Label(
                    if (others == 0) "Renaming {name}: Enter renames it in this file, Esc here only".loc("name" to renaming.oldName)
                    else "Renaming {name}: Enter renames it in {count} other file too, Esc here only".loc(others, "Renaming {name}: Enter renames it in {count} other files too, Esc here only", "name" to renaming.oldName),
                    style = Theme.type.small, color = Theme.colors.textSecondary,
                )
            }
            introduce?.naming?.let { naming ->
                Spacer(Modifier.width(10.dp))
                Label(
                    if (naming.parts > 1) "Name each part: Tab goes to the next, Shift+Tab back; Enter past the last or Esc keeps them".loc
                    else "Name the variable: typed at every use; ↑↓ a name suggested, Enter or Esc keeps it".loc,
                    style = Theme.type.small, color = Theme.colors.textSecondary,
                )
            }
            if (extract?.naming != null) {
                Spacer(Modifier.width(10.dp))
                Label("Name the function: typed in its declaration and its call; ↑↓ a name suggested, Enter or Esc keeps it".loc, style = Theme.type.small, color = Theme.colors.textSecondary)
            }
            if (editor.selections.size > 1) {
                Spacer(Modifier.width(10.dp))
                Label("{count} caret".loc(editor.selections.size, "{count} carets"), style = Theme.type.small, color = Theme.colors.textSecondary)
            }
            Spacer(Modifier.weight(1f))
            // Whether it is saved its tab's mark says (ux-standards W8).
            Label(document.encoding.label, style = Theme.type.small, color = Theme.colors.textMuted)
            Spacer(Modifier.width(12.dp))
            Label(if (editor.buffer.lineSeparator == "\r\n") "CRLF" else "LF", style = Theme.type.small, color = Theme.colors.textMuted)
            Spacer(Modifier.width(9.dp))
            // A dialect's file is named by its own language, which is read as Kotlin.
            val dialect = ditto.ide.code.kotlin.KotlinDialects.of(document.file.name).takeIf { editor.language === KotlinLanguage }
            LanguageStatus(dialect?.displayName ?: editor.language.displayName, editor.language, document.languageChosen, document.file, document::chooseLanguage)
        }
    }
}

/** Markdown document mode: source, live (WYSIWYG) or preview. */
enum class MarkdownMode { SOURCE, LIVE, PREVIEW }


private val KEY_SOURCE = object : java.awt.Component() {}

/**
 * [event] as the AWT key the keymap reads: the one the window gave, or, for a key made without one (automation, a
 * test), one built from the key and the modifiers held.
 */
/** What IntelliJ's code vision says of [count] usages: "no usages", "1 usage", "4 usages". */
internal fun usagesText(count: Int): String = when (count) {
    0 -> "no usages"
    1 -> "1 usage"
    else -> "$count usages"
}

internal fun awtKeyOf(event: androidx.compose.ui.input.key.KeyEvent): java.awt.event.KeyEvent? {
    (event.nativeKeyEvent as? java.awt.event.KeyEvent)?.let { return it }
    val code = event.key.nativeKeyCode
    if (code == 0) return null
    val modifiers = (if (event.isCtrlPressed) java.awt.event.InputEvent.CTRL_DOWN_MASK else 0) or
        (if (event.isShiftPressed) java.awt.event.InputEvent.SHIFT_DOWN_MASK else 0) or
        (if (event.isAltPressed) java.awt.event.InputEvent.ALT_DOWN_MASK else 0) or
        (if (event.isMetaPressed) java.awt.event.InputEvent.META_DOWN_MASK else 0)
    val id = if (event.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) java.awt.event.KeyEvent.KEY_RELEASED else java.awt.event.KeyEvent.KEY_PRESSED
    return java.awt.event.KeyEvent(KEY_SOURCE, id, 0L, modifiers, code, java.awt.event.KeyEvent.CHAR_UNDEFINED)
}
