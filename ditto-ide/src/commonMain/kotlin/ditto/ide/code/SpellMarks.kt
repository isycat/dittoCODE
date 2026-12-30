package ditto.ide.code

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import toolkit.ui.spell.SpellChecking
import toolkit.ui.spell.SpellSession
import toolkit.ui.spell.SpellWord

/**
 * The misspelled words of one editor's text, kept current: read again once typing has rested, away from the interface's
 * thread (the system's checker may wait), and again as a word is ignored or added. Offsets are those of the editor's text
 * as it was read; a view draws them only while [revision] is the editor's.
 */
class SpellMarks(private val editor: CodeEditor) {
    /** The words found, and the revision of the text they were found in. */
    var words: List<SpellWord> by mutableStateOf(emptyList())
        private set
    var revision: Long by mutableStateOf(-1)
        private set

    private var cachedWords: List<SpellWord>? = null
    private var cachedRevision: Long = -1L
    private var cachedMarks: List<CodeMark> = emptyList()

    private var checkedRevision: Long = -1L
    private var checkedSession: SpellSession? = null
    private var checkedSessionRevision: Int = -1
    private var checkedFrom: Int = -1
    private var checkedTo: Int = -1
    private var checkedClean: Int = -1

    /** The words as marks for a code view, cached per checked revision so recompositions reuse the same list. */
    fun marks(): List<CodeMark> {
        val currentRevision = editor.revision
        if (revision != currentRevision) return emptyList()
        val currentWords = words
        if (cachedWords === currentWords && cachedRevision == currentRevision) return cachedMarks
        val buffer = editor.buffer
        val built = if (currentWords.isEmpty()) emptyList() else currentWords.map { word ->
            CodeMark(buffer.placeOf(word.range.first), buffer.placeOf(word.range.last + 1), error = false, message = "Misspelled: ${word.text}", spelling = true)
        }
        cachedWords = currentWords
        cachedRevision = currentRevision
        cachedMarks = built
        return built
    }

    /** The word at [offset], or null. */
    fun wordAt(offset: Int): SpellWord? {
        if (revision != editor.revision) return null
        val list = words
        var low = 0
        var high = list.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val item = list[mid]
            when {
                offset < item.range.first -> high = mid - 1
                offset > item.range.last + 1 -> low = mid + 1
                else -> return if (mid > 0 && offset <= list[mid - 1].range.last + 1) list[mid - 1] else item
            }
        }
        return null
    }

    /** Keeps [words] current until cancelled: the editor's text, the session and a word ignored or added, each read again after [restMillis]. */
    suspend fun follow(restMillis: Long = 400) {
        // The system's checker, found once, away from the interface's thread.
        withContext(ditto.ide.ioDispatcher) { installSystemSpelling() }
        snapshotFlow { Triple(editor.revision, SpellChecking.active, SpellChecking.active?.revision) to editor.inSight }.collectLatest { (state, sight) ->
            val (revision, session, _) = state
            if (session == null) {
                words = emptyList()
                checkedSession = null
                return@collectLatest
            }
            if (covers(session, revision, sight)) return@collectLatest
            delay(restMillis)
            read(session, revision)
        }
    }

    private fun covers(session: SpellSession, revision: Long, sight: IntRange): Boolean {
        if (checkedRevision != revision || checkedSession !== session || checkedSessionRevision != session.revision) return false
        val lastLine = editor.buffer.lineCount - 1
        val prose = editor.language.prose
        val cleanNow = if (prose != null) Int.MAX_VALUE else minOf(editor.highlighter.cleanLine, checkedTo + 1)
        if (checkedClean != cleanNow) return false
        val topOk = checkedFrom == 0 || sight.first >= checkedFrom + AROUND / 2
        val bottomOk = checkedTo == lastLine || sight.last <= checkedTo - AROUND / 2
        return topOk && bottomOk
    }

    /**
     * Reads the words of the text as it is at [revision] with [session], where it has not moved on: those of the lines in
     * sight and [AROUND] lines either side, capped to [MAX_CHARS], so a huge or minified text costs what a small one does,
     * read again as the view moves on. IntelliJ IDEA stops checking a file over 2.5 MB and VS Code's spell checker reads a
     * file's first 500 KB; this reads wherever the person looks.
     */
    suspend fun read(session: SpellSession, revision: Long) {
        val buffer = editor.buffer
        val sight = editor.inSight
        val window = boundedWindow(buffer, sight)
        val prose = editor.language.prose
        val sessionRevision = session.revision
        if (window == null) {
            if (editor.revision != revision) return
            words = emptyList()
            this.revision = revision
            checkedRevision = revision
            checkedSession = session
            checkedSessionRevision = sessionRevision
            checkedFrom = sight.first.coerceIn(0, buffer.lineCount - 1)
            checkedTo = checkedFrom
            checkedClean = Int.MAX_VALUE
            return
        }
        val from = window.first
        val to = window.last
        val cleanNow = if (prose != null) Int.MAX_VALUE else minOf(editor.highlighter.cleanLine, to + 1)
        if (checkedRevision == revision && checkedSession === session && checkedSessionRevision == sessionRevision && checkedFrom == from && checkedTo == to && checkedClean == cleanNow) return
        val base = buffer.offsetOf(Place(from, 0))
        val text = buffer.text(Place(from, 0), Place(to, buffer.lineLength(to)))
        val rawRegions = if (prose != null) null else SpellRegions.rawCommentsAndStrings(editor, from, to)
        val lines = if (prose != null && from > 0) List(from) { buffer.line(it) } else null
        val found = withContext(Dispatchers.Default) {
            val read = prose?.let { p -> p.of(text, lines?.let { p.stateAt(it, from) }) }
                ?: SpellRegions.prose(text, rawRegions.orEmpty())
            session.check(text, read).map { if (base == 0) it else SpellWord(it.text, (it.range.first + base)..(it.range.last + base)) }
        }
        if (editor.revision != revision) return
        words = found
        this.revision = revision
        checkedRevision = revision
        checkedSession = session
        checkedSessionRevision = sessionRevision
        checkedFrom = from
        checkedTo = to
        checkedClean = cleanNow
    }

    private fun boundedWindow(buffer: TextBuffer, sight: IntRange): IntRange? {
        val lastLine = buffer.lineCount - 1
        val targetFrom = (sight.first - AROUND).coerceIn(0, lastLine)
        val targetTo = (sight.last + AROUND).coerceIn(targetFrom, lastLine)
        if (spanChars(buffer, targetFrom, targetTo) <= MAX_CHARS) return targetFrom..targetTo
        var from = sight.first.coerceIn(0, lastLine)
        var to = sight.last.coerceIn(from, lastLine)
        if (buffer.lineLength(from) > MAX_CHARS) return null
        while (to > from && spanChars(buffer, from, to) > MAX_CHARS) to--
        var chars = spanChars(buffer, from, to)
        while (from > targetFrom || to < targetTo) {
            var expanded = false
            if (from > targetFrom) {
                val add = buffer.lineLength(from - 1) + 1
                if (chars + add <= MAX_CHARS) {
                    from--
                    chars += add
                    expanded = true
                }
            }
            if (to < targetTo) {
                val add = buffer.lineLength(to + 1) + 1
                if (chars + add <= MAX_CHARS) {
                    to++
                    chars += add
                    expanded = true
                }
            }
            if (!expanded) break
        }
        return from..to
    }

    private fun spanChars(buffer: TextBuffer, from: Int, to: Int): Int =
        buffer.offsetOf(Place(to, buffer.lineLength(to))) - buffer.offsetOf(Place(from, 0))

    companion object {
        /** How many lines either side of those in sight are read: a file of up to twice this many is read whole. */
        const val AROUND = 2_000

        /** The most characters read in one spell-check window so minified or huge-line files never stall the UI thread. */
        const val MAX_CHARS = 512 * 1024
    }
}
